import { mkdir, mkdtemp, readFile, readdir, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import jwt from 'jsonwebtoken';
import request from 'supertest';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { app } from '../src/app.js';

const image = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aJ5sAAAAASUVORK5CYII=',
  'base64',
);
const instant = Date.parse('2026-01-01T16:02:03.004Z');
const route = `/api/screen-records/${instant}`;
let parent: string;
let attachments: string;

function token(id: number) {
  return `Bearer ${jwt.sign({ sub: String(id) }, process.env.JWT_SECRET_KEY!)}`;
}

describe('screenshot archive', () => {
  beforeEach(async () => {
    parent = await mkdtemp(path.join(os.tmpdir(), 'gouye-screen-test-'));
    attachments = path.join(parent, 'attachments');
    await mkdir(attachments);
    vi.stubEnv('GOUYE_SCREENSHOT_ATTACHMENTS_DIR', attachments);
    vi.stubEnv('GOUYE_SCREENSHOT_OWNER_ID', '5');
  });

  afterEach(async () => {
    vi.restoreAllMocks();
    vi.unstubAllEnvs();
    await rm(parent, { recursive: true, force: true });
  });

  it('requires authentication and allows only the configured attachments owner', async () => {
    await request(app).post(route).expect(401);
    await request(app).post(route).set('Authorization', token(6)).expect(403);
    expect(await readdir(attachments)).toEqual([]);
  });

  it('uses Beijing receipt time, separates collisions and deduplicates retries across days', async () => {
    const now = vi.spyOn(Date, 'now').mockReturnValue(instant + 86400000);
    const upload = (body = image) => request(app).post(route).set('Authorization', token(5))
      .type('application/octet-stream').send(body).expect(201);
    const [first, retry] = await Promise.all([upload(), upload()]);
    expect(first.body.data.path).toBe('app/2026-01-03/000203.png');
    expect(retry.body.data.path).toBe(first.body.data.path);
    const other = Buffer.concat([image, Buffer.from('2')]);
    const second = await upload(other);
    expect(second.body.data.path).toBe('app/2026-01-03/000203-1.png');
    now.mockReturnValue(instant + 2 * 86400000);
    expect((await upload()).body.data.path).toBe(first.body.data.path);
    expect(await readFile(path.join(attachments, first.body.data.path))).toEqual(image);
    expect(await readFile(path.join(attachments, second.body.data.path))).toEqual(other);
    expect(await readdir(path.join(attachments, 'app'))).toEqual(['2026-01-03']);
  });

  it('rejects non-images and oversized uploads before creating an attachment', async () => {
    const upload = (body: Buffer) => request(app).post(route).set('Authorization', token(5))
      .type('application/octet-stream').send(body);
    await upload(Buffer.from('not an image')).expect(415);
    await upload(Buffer.alloc(8 * 1024 * 1024 + 1)).expect(413);
    expect(await readdir(attachments)).toEqual([]);
  });
});
