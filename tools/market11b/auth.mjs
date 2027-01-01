import http from 'node:http';
import crypto from 'node:crypto';
const jwtSecret = process.env.LOCAL_JWT_SECRET;
if (!jwtSecret) throw Error('Missing local secret');
const USER_ALPHA = { id: '44444444-4444-4444-8444-000000000001', email: 'alpha@local.invalid', username: 'AlphaE2E' };
const USER_BETA = { id: '44444444-4444-4444-8444-000000000002', email: 'beta@local.invalid', username: 'BetaE2E' };

function signJwt(user) {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const now = Math.floor(Date.now() / 1000);
  const payload = Buffer.from(JSON.stringify({
    sub: user.id,
    aud: 'authenticated',
    role: 'authenticated',
    email: user.email,
    iat: now,
    exp: now + 3600,
  })).toString('base64url');
  const sig = crypto.createHmac('sha256', jwtSecret).update(`${header}.${payload}`).digest('base64url');
  return `${header}.${payload}.${sig}`;
}

const authStubServer = http.createServer((req, res) => {
  const origin = 'http://127.0.0.1:5183';
  res.setHeader('Access-Control-Allow-Origin', origin);
  res.setHeader('Access-Control-Allow-Headers', 'authorization, x-client-info, apikey, content-type, x-supabase-api-version');
  res.setHeader('Access-Control-Allow-Methods', 'GET, POST, PUT, DELETE, OPTIONS');
  if (req.method === 'OPTIONS') {
    res.writeHead(204);
    res.end();
    return;
  }

  const chunks = [];
  req.on('data', (c) => chunks.push(c));
  req.on('end', () => {
    const urlPath = (req.url || '').split('?')[0];
    const bodyText = Buffer.concat(chunks).toString('utf8');
    if (urlPath === '/auth/v1/token') {
      let body;
      try { body = JSON.parse(bodyText) }
      catch { res.writeHead(400); res.end(); return }
      const user = body.email === USER_BETA.email ? USER_BETA : (body.email === USER_ALPHA.email ? USER_ALPHA : null);
      if (!user || body.password !== 'local-bench-pass') {
        res.writeHead(400, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ error: 'invalid_grant', error_description: 'Unknown synthetic user' }));
        return;
      }
      const token = signJwt(user);
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({
        access_token: token,
        token_type: 'bearer',
        expires_in: 3600,
        expires_at: Math.floor(Date.now() / 1000) + 3600,
        refresh_token: `local-refresh-${user.username}`,
        user: {
          id: user.id,
          aud: 'authenticated',
          role: 'authenticated',
          email: user.email,
          user_metadata: { username: user.username },
        },
      }));
      return;
    }
    if (urlPath === '/auth/v1/logout') {
      res.writeHead(204);
      res.end();
      return;
    }
    if (urlPath === '/auth/v1/user') {
      const auth = req.headers.authorization || '';
      const token = auth.replace(/^Bearer\s+/i, '');
      try {
        const sub = JSON.parse(Buffer.from(token.split('.')[1], 'base64url').toString('utf8')).sub;
        const user = sub === USER_BETA.id ? USER_BETA : USER_ALPHA;
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ id: user.id, aud: 'authenticated', role: 'authenticated', email: user.email, user_metadata: { username: user.username } }));
      } catch {
        res.writeHead(401, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ error: 'unauthorized' }));
      }
      return;
    }
    res.writeHead(404, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ error: 'not_found', path: urlPath }));
  });
});

authStubServer.listen(54321,'127.0.0.1');
