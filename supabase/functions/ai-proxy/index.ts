/**
 * NutriSnap – Vermittler für KI- und Nährwert-Dienste.
 *
 * Die API-Keys liegen als Secrets hier statt in der APK, aus der sie jeder auslesen könnte.
 * Aufruf: /functions/v1/ai-proxy/<dienst>/<originaler Pfad>, Antwort wird unverändert durchgereicht.
 *
 * Schutz: nur angemeldete Nutzer, nur die unten gelisteten Pfade, Limit pro Nutzer.
 * verify_jwt ist aus, weil die Funktion das Token selbst bei Supabase Auth prüft –
 * der öffentliche Anon-Key allein genügt dadurch nicht.
 *
 * Secrets: GROQ_API_KEY, GEMINI_API_KEY, GROK_API_KEY, ZENMUX_API_KEY, CLOUDFLARE_ACCOUNT_ID,
 *          CLOUDFLARE_API_TOKEN, USDA_API_KEY, NUTRITIONIX_APP_ID, NUTRITIONIX_API_KEY
 * Optional: ALLOWED_EMAILS (Komma-getrennt) lässt nur diese Konten zu.
 */
type Env = (name: string) => string | undefined;

interface Provider {
  host: string;
  secrets: string[];
  routes: { method: string; path: RegExp }[];
  /** Setzt die Zugangsdaten auf die ausgehende Anfrage. */
  auth: (url: URL, headers: Headers, secret: string[]) => void;
}

const bearer = (_: URL, h: Headers, s: string[]) => h.set("Authorization", `Bearer ${s[0]}`);

export const PROVIDERS: Record<string, Provider> = {
  groq: {
    host: "api.groq.com",
    secrets: ["GROQ_API_KEY"],
    routes: [{ method: "POST", path: /^\/openai\/v1\/(chat\/completions|audio\/transcriptions)$/ }],
    auth: bearer,
  },
  gemini: {
    host: "generativelanguage.googleapis.com",
    secrets: ["GEMINI_API_KEY"],
    routes: [{ method: "POST", path: /^\/v1beta\/models\/[\w.-]+:generateContent$/ }],
    auth: (_, h, s) => h.set("x-goog-api-key", s[0]),
  },
  grok: {
    host: "api.x.ai",
    secrets: ["GROK_API_KEY"],
    routes: [{ method: "POST", path: /^\/v1\/images\/generations$/ }],
    auth: bearer,
  },
  zenmux: {
    host: "zenmux.ai",
    secrets: ["ZENMUX_API_KEY"],
    routes: [{
      method: "POST",
      path: /^\/api\/(v1\/images\/generations|v1beta\/models\/google\/[\w.-]+:generateContent)$/,
    }],
    auth: bearer,
  },
  cloudflare: {
    host: "api.cloudflare.com",
    secrets: ["CLOUDFLARE_API_TOKEN", "CLOUDFLARE_ACCOUNT_ID"],
    routes: [{
      method: "POST",
      path: /^\/client\/v4\/accounts\/via-server\/ai\/run\/@cf\/black-forest-labs\/flux-1-schnell$/,
    }],
    auth: (u, h, s) => {
      u.pathname = u.pathname.replace("/accounts/via-server/", `/accounts/${s[1]}/`);
      bearer(u, h, s);
    },
  },
  usda: {
    host: "api.nal.usda.gov",
    secrets: ["USDA_API_KEY"],
    routes: [{ method: "GET", path: /^\/fdc\/v1\/(foods\/search|food\/\d+)$/ }],
    auth: (u, _, s) => u.searchParams.set("api_key", s[0]),
  },
  nutritionix: {
    host: "trackapi.nutritionix.com",
    secrets: ["NUTRITIONIX_APP_ID", "NUTRITIONIX_API_KEY"],
    routes: [
      { method: "POST", path: /^\/v2\/natural\/nutrients$/ },
      { method: "GET", path: /^\/v2\/search\/(instant|item)$/ },
    ],
    auth: (_, h, s) => {
      h.set("x-app-id", s[0]);
      h.set("x-app-key", s[1]);
    },
  },
};

const MAX_BODY_BYTES = 26 * 1024 * 1024; // Groq nimmt höchstens 25 MB Audio
const REQUESTS_PER_MINUTE = 60;
const USER_CACHE_MS = 5 * 60_000;

const fail = (status: number, message: string) =>
  new Response(JSON.stringify({ error: { message, source: "ai-proxy" } }), {
    status,
    headers: { "Content-Type": "application/json" },
  });

export function createHandler(env: Env, doFetch: typeof fetch = fetch, now: () => number = Date.now) {
  const users = new Map<string, { id: string; email: string; until: number }>();
  const calls = new Map<string, number[]>();

  async function user(token: string) {
    const hit = users.get(token);
    if (hit && hit.until > now()) return hit;
    users.delete(token);
    const res = await doFetch(`${env("SUPABASE_URL")}/auth/v1/user`, {
      headers: { Authorization: `Bearer ${token}`, apikey: env("SUPABASE_ANON_KEY") ?? "" },
    });
    if (!res.ok) {
      await res.body?.cancel();
      return null;
    }
    const data = await res.json();
    if (!data?.id) return null;
    if (users.size > 500) users.clear();
    const entry = { id: data.id as string, email: String(data.email ?? "").toLowerCase(), until: now() + USER_CACHE_MS };
    users.set(token, entry);
    return entry;
  }

  function overLimit(id: string): boolean {
    const recent = (calls.get(id) ?? []).filter((t) => t > now() - 60_000);
    const over = recent.length >= REQUESTS_PER_MINUTE;
    if (!over) recent.push(now());
    calls.set(id, recent);
    return over;
  }

  return async (req: Request): Promise<Response> => {
    const incoming = new URL(req.url);
    const match = incoming.pathname.match(/\/ai-proxy\/([a-z]+)(\/.*)$/);
    const provider = match && Object.hasOwn(PROVIDERS, match[1]) ? PROVIDERS[match[1]] : null;
    if (!match || !provider) return fail(404, "Unbekannter Dienst");

    const token = req.headers.get("Authorization")?.replace(/^Bearer\s+/i, "") ?? "";
    const account = token ? await user(token) : null;
    if (!account) return fail(401, "Bitte in der App neu anmelden");
    const allowed = (env("ALLOWED_EMAILS") ?? "").split(",").map((e) => e.trim().toLowerCase()).filter(Boolean);
    if (allowed.length > 0 && !allowed.includes(account.email)) return fail(403, "Konto nicht freigeschaltet");

    if (!provider.routes.some((r) => r.method === req.method && r.path.test(match[2]))) {
      return fail(404, "Pfad nicht erlaubt");
    }
    const secrets = provider.secrets.map((name) => env(name)?.trim() ?? "");
    if (secrets.some((s) => !s)) return fail(503, `Auf dem Server fehlt ${provider.secrets.join(" / ")}`);
    if (Number(req.headers.get("Content-Length") ?? 0) > MAX_BODY_BYTES) return fail(413, "Anfrage zu gross");
    if (overLimit(account.id)) return fail(429, "Zu viele Anfragen, bitte kurz warten");

    const target = new URL(`https://${provider.host}${match[2]}${incoming.search}`);
    // Nur Unverfängliches weitergeben: Token und Cookies der App gehen den Anbieter nichts an.
    const headers = new Headers();
    for (const name of ["Content-Type", "Accept"]) {
      const value = req.headers.get(name);
      if (value) headers.set(name, value);
    }
    provider.auth(target, headers, secrets);

    try {
      const res = await doFetch(target, {
        method: req.method,
        headers,
        body: req.method === "GET" ? undefined : await req.arrayBuffer(),
        redirect: "manual",
      });
      const out = new Headers();
      for (const name of ["Content-Type", "Retry-After"]) {
        const value = res.headers.get(name);
        if (value) out.set(name, value);
      }
      return new Response(res.body, { status: res.status, headers: out });
    } catch (e) {
      // Nur die Fehlerart: die Meldung kann die Adresse samt Key enthalten.
      console.error("ai-proxy", match[1], (e as Error).name);
      return fail(502, "Dienst nicht erreichbar");
    }
  };
}

if (import.meta.main) Deno.serve(createHandler((name) => Deno.env.get(name)));
