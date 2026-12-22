import { createHandler } from "./index.ts";

const eq = (a: unknown, b: unknown) => {
  if (a !== b) throw new Error(`erwartet ${b}, war ${a}`);
};
const BASE = "https://x.supabase.co/functions/v1/ai-proxy";
const ENV: Record<string, string> = {
  SUPABASE_URL: "https://x.supabase.co", SUPABASE_ANON_KEY: "anon", GROQ_API_KEY: "geheim-groq",
  USDA_API_KEY: "geheim-usda", CLOUDFLARE_API_TOKEN: "geheim-cf", CLOUDFLARE_ACCOUNT_ID: "konto",
};
function setup(env = ENV) {
  const sent: { url: string; headers: Headers }[] = [];
  const mock = ((input: URL | string, init?: RequestInit) => {
    const url = String(input), headers = new Headers(init?.headers);
    if (url.endsWith("/auth/v1/user")) {
      return Promise.resolve(headers.get("Authorization") === "Bearer gut"
        ? Response.json({ id: "u1", email: "A@b.ch" }) : new Response("{}", { status: 401 }));
    }
    sent.push({ url, headers });
    return Promise.resolve(Response.json({ ok: 1 }, { status: 200, headers: { "Set-Cookie": "a=b" } }));
  }) as typeof fetch;
  return { sent, handler: createHandler((n) => env[n], mock) };
}
const post = (path: string, token = "gut") =>
  new Request(BASE + path, { method: "POST", body: "{}", headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" } });

Deno.test("setzt den Server-Key und gibt das Nutzer-Token nicht weiter", async () => {
  const { sent, handler } = setup();
  const res = await handler(post("/groq/openai/v1/chat/completions"));
  eq(res.status, 200);
  eq(sent[0].url, "https://api.groq.com/openai/v1/chat/completions");
  eq(sent[0].headers.get("Authorization"), "Bearer geheim-groq");
  eq(res.headers.get("Set-Cookie"), null);
});
Deno.test("ohne gültige Anmeldung geht nichts raus", async () => {
  const { sent, handler } = setup();
  eq((await handler(post("/groq/openai/v1/chat/completions", "anon"))).status, 401);
  eq((await handler(new Request(BASE + "/groq/openai/v1/chat/completions", { method: "POST" }))).status, 401);
  eq(sent.length, 0);
});
Deno.test("fremde Pfade, Methoden und Dienste sind gesperrt", async () => {
  const { sent, handler } = setup();
  for (const p of ["/groq/openai/v1/models", "/groq/openai/v1/chat/completions/../models", "/evil/x", "/constructor/x", "/usda/fdc/v1/foods/search"]) {
    eq((await handler(post(p))).status, 404);
  }
  eq(sent.length, 0);
});
Deno.test("USDA-Key und Cloudflare-Konto werden eingesetzt", async () => {
  const { sent, handler } = setup();
  await handler(new Request(BASE + "/usda/fdc/v1/foods/search?query=apple&api_key=via-server", { headers: { Authorization: "Bearer gut" } }));
  eq(new URL(sent[0].url).searchParams.get("api_key"), "geheim-usda");
  eq(new URL(sent[0].url).searchParams.get("query"), "apple");
  await handler(post("/cloudflare/client/v4/accounts/via-server/ai/run/@cf/black-forest-labs/flux-1-schnell"));
  eq(sent[1].url, "https://api.cloudflare.com/client/v4/accounts/konto/ai/run/@cf/black-forest-labs/flux-1-schnell");
});
Deno.test("fehlendes Secret, gesperrtes Konto und Limit", async () => {
  const { handler } = setup();
  eq((await handler(post("/gemini/v1beta/models/gemini-x:generateContent"))).status, 503);
  eq((await setup({ ...ENV, ALLOWED_EMAILS: "wer@anders.ch" }).handler(post("/groq/openai/v1/chat/completions"))).status, 403);
  eq((await setup({ ...ENV, ALLOWED_EMAILS: "a@b.ch" }).handler(post("/groq/openai/v1/chat/completions"))).status, 200);
  for (let i = 0; i < 60; i++) eq((await handler(post("/groq/openai/v1/chat/completions"))).status, 200);
  eq((await handler(post("/groq/openai/v1/chat/completions"))).status, 429);
});
