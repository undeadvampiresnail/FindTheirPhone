// Runs the real server code on this computer, with Google's push service faked.
import { generateKeyPairSync } from 'node:crypto';
import { Miniflare, Response } from 'miniflare';

/** [onPush] gets each push message and returns the status Google would answer with. */
export function startServer(onPush, options = {}) {
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const account = {
    project_id: 'demo',
    client_email: 'push@demo.example',
    private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
  };
  return new Miniflare({
    ...options,
    modules: true,
    modulesRules: [{ type: 'ESModule', include: ['**/*.js'] }],
    scriptPath: 'src/index.js',
    compatibilityDate: '2026-01-01',
    durableObjects: { LINKS: { className: 'Link', useSQLite: true } },
    bindings: { FCM_SERVICE_ACCOUNT: JSON.stringify(account) },
    outboundService: async (request) => {
      if (request.url.includes('oauth2')) return Response.json({ access_token: 'token', expires_in: 3600 });
      if (request.headers.get('authorization') !== 'Bearer token') return new Response('', { status: 401 });
      return new Response('{}', { status: onPush((await request.json()).message) });
    },
  });
}
