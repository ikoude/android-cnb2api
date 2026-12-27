// Cloudflare Worker：CNB2API Android「在线设备」统计服务
// 绑定 KV namespace 到变量名 ONLINE；客户端 POST /presence + GET /count。
const WINDOW_SEC = 300;
const PREFIX = 'presence:';
const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type, User-Agent',
  'Access-Control-Max-Age': '86400',
};

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json; charset=utf-8', ...CORS },
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });

    if (url.pathname === '/presence' && request.method === 'POST') {
      let data;
      try { data = await request.json(); } catch { return json({ error: 'bad json' }, 400); }
      const id = String(data.id || '');
      if (!/^[a-f0-9]{16,64}$/.test(id)) return json({ error: 'bad id' }, 400);
      await env.ONLINE.put(PREFIX + id, JSON.stringify({
        at: Date.now(),
        version: String(data.version || '').slice(0, 32),
      }), { expirationTtl: WINDOW_SEC });
      return json({ ok: true, windowSec: WINDOW_SEC });
    }

    if (url.pathname === '/count' && request.method === 'GET') {
      const now = Date.now();
      const list = await env.ONLINE.list({ prefix: PREFIX, limit: 1000 });
      let online = 0;
      for (const key of list.keys) {
        const raw = await env.ONLINE.get(key.name);
        let at = 0;
        try { at = Number(JSON.parse(raw || '{}').at || 0); } catch {}
        if (at > 0 && now - at < WINDOW_SEC * 1000) online++;
        else await env.ONLINE.delete(key.name);
      }
      return json({ online, windowSec: WINDOW_SEC, at: now });
    }

    return json({ error: 'not found' }, 404);
  },
};
