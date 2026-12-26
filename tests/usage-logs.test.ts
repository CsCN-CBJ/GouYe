import { randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import request from 'supertest';
import { vi } from 'vitest';
import prisma from '../src/prisma.js';
import { app, authHeader, createAuthenticatedUser } from './helpers.js';

it('only accepts sanitized logs from the paired device, deduplicates retries and purges old rows', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'usage-logs-'));
  try {
    const { userId, token } = await createAuthenticatedUser();
    vi.stubEnv('GOUYE_MORNING_DIR', dir);
    vi.stubEnv('GOUYE_SCREENSHOT_OWNER_ID', String(userId));
    const device = randomUUID();
    const result = await request(app).post('/api/app-usage/sync-device').set(authHeader(token)).send({ device });
    expect(result.status).toBe(200);
    const upload = result.body.data.token;
    await request(app).get('/api/assets/history').set(authHeader(upload)).expect(401);
    await request(app).post('/api/assets/confirm').set(authHeader(upload)).send({}).expect(401);
    const entry = { id: randomUUID(), version: '1.2.6', kind: 'sync', at: Date.now(), detail: '晨间同步开始' };
    const send = (entries: unknown[], grant = upload, id = device) =>
      request(app).post('/api/app-usage/devices/' + id + '/logs').set(authHeader(grant)).send({ entries });
    const count = async () => Number((await prisma.$queryRaw<{ n: bigint }[]>`SELECT count(*) AS n FROM app_run_logs`)[0].n);
    expect((await send([entry], token)).status).toBe(401);
    expect((await send([entry], upload, randomUUID())).status).toBe(403);
    expect((await send([entry, { ...entry, detail: 'Bearer secret' }])).status).toBe(400);
    expect(await count()).toBe(0);
    expect((await send([entry])).body.data).toEqual({ accepted: 1, last: entry.id });
    expect((await send([entry])).status).toBe(200);
    expect(await count()).toBe(1);
    const url = '/api/app-usage/devices/' + device + '/logs';
    const date = new Date(entry.at + 8 * 3600000).toISOString().slice(0, 10);
    const read = (q: string, credential = token) => request(app).get(url + q).set(authHeader(credential));
    const logs = await read('?from=' + date + '&to=' + date + '&kind=sync');
    expect(logs.status).toBe(200);
    expect(logs.body.data).toHaveLength(1);
    expect(Date.parse(logs.body.data[0].occurred_at)).toBe(entry.at);
    expect(logs.body.data[0].received_at).toMatch(/\+08:00$/);
    expect((await read('?kind=error')).body.data).toEqual([]);
    expect((await read('?from=2026-02-31')).status).toBe(400);
    expect((await read('', upload)).status).toBe(401);
    expect((await read('', (await createAuthenticatedUser()).token)).body.data).toEqual([]);
    await prisma.$executeRaw`UPDATE app_run_logs SET occurred_at=1`;
    expect((await send([{ ...entry, id: randomUUID() }])).status).toBe(200);
    expect(await count()).toBe(1);
    await request(app).post('/api/app-usage/sync-revoke').set(authHeader(upload)).send({});
    expect((await send([entry])).status).toBe(401);
  } finally {
    vi.unstubAllEnvs();
    rmSync(dir, { recursive: true, force: true });
  }
});
