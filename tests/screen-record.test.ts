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
let diary: string;

function token(id: number) {
  return `Bearer ${jwt.sign({ sub: String(id) }, process.env.JWT_SECRET_KEY!)}`;
}

describe('screenshot archive', () => {
  beforeEach(async () => {
    parent = await mkdtemp(path.join(os.tmpdir(), 'gouye-screen-test-'));
    diary = path.join(parent, 'notes');
    await mkdir(diary);
    vi.stubEnv('GOUYE_SCREENSHOT_NOTES_DIR', diary);
    vi.stubEnv('GOUYE_SCREENSHOT_OWNER_ID', '5');
  });

  afterEach(async () => {
    vi.unstubAllEnvs();
    await rm(parent, { recursive: true, force: true });
  });

  it('requires authentication and allows only the configured diary owner', async () => {
    await request(app).post(route).expect(401);
    await request(app).post(route).set('Authorization', token(6)).expect(403);
    expect(await readdir(diary)).toEqual([]);
  });

  it('archives an image by Beijing share time and can retry without duplicating it', async () => {
    const upload = () => request(app).post(route).set('Authorization', token(5))
      .type('application/octet-stream').send(image).expect(201);
    const first = await upload();
    const second = await upload();
    expect(first.body.data.path).toMatch(/^附件\/屏幕记录\/2026-01-02\/000203-[a-f0-9]{64}\.png$/);
    expect(second.body.data.path).toBe(first.body.data.path);
    const file = path.join(diary, first.body.data.path);
    expect(await readFile(file)).toEqual(image);
    expect(await readdir(path.dirname(file))).toHaveLength(1);
    expect(await readdir(parent)).toEqual(['notes']);
  });

  it('rejects non-images and oversized uploads before creating an attachment', async () => {
    const upload = (body: Buffer) => request(app).post(route).set('Authorization', token(5))
      .type('application/octet-stream').send(body);
    await upload(Buffer.from('not an image')).expect(415);
    await upload(Buffer.alloc(8 * 1024 * 1024 + 1)).expect(413);
    expect(await readdir(diary)).toEqual([]);
  });
});
