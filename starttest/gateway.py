"""Nachbildung des Supabase-Tors: /rest/v1 → PostgREST, /auth/v1 → erneuert Tokens. Zählt alle Anfragen."""
import base64, hashlib, hmac, http.client, http.server, json, threading, time, urllib.parse
SECRET = b'nur-fuer-den-test-0123456789abcdef0123456789'
UID = '11111111-1111-1111-1111-111111111111'
S = {'mode': 'ok', 'left': 0, 'log': [], 'last': time.time(), 'refresh_ok': True, 'delay': 0.05}
L = threading.Lock()

def b64(b): return base64.urlsafe_b64encode(b).rstrip(b'=').decode()
def jwt(role='authenticated', sub=UID, ttl=3600):
    now = int(time.time())
    h = b64(json.dumps({'alg': 'HS256', 'typ': 'JWT'}).encode()); p = b64(json.dumps({'role': role, 'sub': sub, 'aud': 'authenticated', 'iat': now, 'exp': now + ttl}).encode())
    return f'{h}.{p}.' + b64(hmac.new(SECRET, f'{h}.{p}'.encode(), hashlib.sha256).digest())
def session(ttl=3600):
    return {'access_token': jwt(ttl=ttl), 'refresh_token': 'r' + str(int(time.time() * 1000)), 'token_type': 'bearer', 'expires_in': ttl, 'expires_at': int(time.time()) + ttl,
            'user': {'id': UID, 'aud': 'authenticated', 'role': 'authenticated', 'email': 'test@example.com'}}

class H(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, *a): pass
    def body(self):
        if 'chunked' in (self.headers.get('Transfer-Encoding') or ''):
            out = b''
            while True:
                n = int(self.rfile.readline().split(b';')[0].strip() or b'0', 16)
                if n == 0: self.rfile.readline(); return out
                out += self.rfile.read(n); self.rfile.readline()
        return self.rfile.read(int(self.headers.get('Content-Length') or 0))
    def answer(self, status, data, headers=()):
        self.send_response(status)
        for k, v in headers: self.send_header(k, v)
        self.send_header('Content-Length', str(len(data))); self.end_headers()
        if self.command != 'HEAD': self.wfile.write(data)
    def handle_any(self):
        u = urllib.parse.urlsplit(self.path); body = self.body()
        if u.path == '/__set':
            q = dict(urllib.parse.parse_qsl(u.query))
            with L:
                for k, v in q.items(): S[k] = type(S[k])(json.loads(v)) if not isinstance(S[k], str) else v
            return self.answer(200, b'{}')
        if u.path == '/__log':
            with L: data = json.dumps({'log': S['log'], 'idle': time.time() - S['last']}).encode(); 
            if 'reset' in u.query:
                with L: S['log'] = []
            return self.answer(200, data)
        time.sleep(S['delay'])
        with L:
            S['last'] = time.time(); cut = False
            if S['mode'] == 'cut':
                S['left'] -= 1; cut = S['left'] < 0
        rec = {'m': self.command, 'p': u.path.replace('/rest/v1', ''), 'q': u.query[:160], 'in': len(body), 'out': 0, 's': 0}
        if cut:
            with L: S['log'].append(rec)
            self.close_connection = True; self.connection.close(); return
        if u.path.startswith('/auth/v1/token'):
            ok = S['refresh_ok']
            data = json.dumps(session() if ok else {'code': 400, 'error_code': 'refresh_token_not_found', 'msg': 'Invalid Refresh Token: Refresh Token Not Found'}).encode()
            status, headers = (200 if ok else 400), [('Content-Type', 'application/json')]
        elif u.path.startswith('/auth/v1/user'):
            status, headers, data = 200, [('Content-Type', 'application/json')], json.dumps(session()['user']).encode()
        elif u.path.startswith('/auth/v1'):
            status, headers, data = 204, [], b''
        else:
            c = http.client.HTTPConnection('127.0.0.1', 3000, timeout=60)
            hs = {k: v for k, v in self.headers.items() if k.lower() not in ('host', 'connection', 'content-length', 'transfer-encoding', 'accept-encoding')}
            c.request(self.command, self.path.replace('/rest/v1', '', 1), body or None, hs)
            r = c.getresponse(); data = r.read(); status = r.status
            headers = [(k, v) for k, v in r.getheaders() if k.lower() not in ('transfer-encoding', 'connection', 'content-length', 'date', 'server')]
            if status >= 400: rec['err'] = data[:300].decode(errors='replace')
        rec['s'] = status; rec['out'] = len(data)
        with L: S['log'].append(rec); S['last'] = time.time()
        self.answer(status, data, headers)
    do_GET = do_POST = do_PATCH = do_DELETE = do_PUT = do_HEAD = do_OPTIONS = handle_any

if __name__ == '__main__':
    http.server.ThreadingHTTPServer(('0.0.0.0', 8000), H).serve_forever()
