import { createHmac, randomUUID } from 'node:crypto';
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import express, { Router } from 'express';
import jwt from 'jsonwebtoken';
import { authMiddleware } from '../middleware/auth.js';

export const morningRouter = Router();
const dateFormat = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai',
  year: 'numeric', month: '2-digit', day: '2-digit' });
const devicePattern = /^[0-9a-f-]{36}$/;
const DAY = 86_400_000;
function read(file: string) {
  try { return JSON.parse(readFileSync(file, 'utf8')); }
  catch (error) { if ((error as NodeJS.ErrnoException).code === 'ENOENT') return null; throw error; }
}
function write(dir: string, name: string, value: unknown) {
  mkdirSync(dir, { recursive: true, mode: 0o700 });
  const temporary = path.join(dir, '.' + randomUUID());
  writeFileSync(temporary, JSON.stringify(value) + '\n', { mode: 0o600, flag: 'wx' });
  renameSync(temporary, path.join(dir, name));
}

morningRouter.use(express.json({ limit: '2kb' }), (_req, res, next) => {
  const dir = process.env.GOUYE_MORNING_DIR;
  const secret = process.env.JWT_SECRET_KEY;
  const owner = Number(process.env.GOUYE_SCREENSHOT_OWNER_ID);
  if (!dir || !path.isAbsolute(dir) || !secret || !Number.isSafeInteger(owner) || owner <= 0) {
    res.status(503).json({ code: 1, message: '晨间同步尚未启用' }); return;
  }
  res.locals.morning = { dir, owner, key: createHmac('sha256', secret).update('gouye:morning-only:v1').digest() };
  next();
});

morningRouter.post('/device', authMiddleware, (req, res) => {
  const { dir, owner, key } = res.locals.morning;
  if (req.userId !== owner) { res.status(403).json({ code: 1, message: '仅指定账号可启用晨间同步' }); return; }
  const device = req.body?.device;
  if (typeof device !== 'string' || !devicePattern.test(device)) {
    res.status(400).json({ code: 1, message: '设备标识无效' }); return;
  }
  const grant = { device, id: randomUUID() };
  const token = jwt.sign(grant, key, { audience: 'gouye-morning', expiresIn: '180d', algorithm: 'HS256' });
  write(dir, 'device.json', grant);
  res.json({ code: 0, data: { token } });
});

morningRouter.use((req, res, next) => {
  const { dir, key } = res.locals.morning;
  const token = req.get('Authorization');
  try {
    if (!token?.startsWith('Bearer ')) throw new Error('Missing token');
    const claims = jwt.verify(token.slice(7), key, { audience: 'gouye-morning', algorithms: ['HS256'] }) as jwt.JwtPayload;
    const grant = read(path.join(dir, 'device.json'));
    if (!grant || claims.id !== grant.id || claims.device !== grant.device) throw new Error('Invalid grant');
    res.locals.grant = grant; next();
  } catch {
    res.status(401).json({ code: 1, message: '请重新授权晨间同步' });
  }
});

morningRouter.post('/revoke', (_req, res) => {
  write(res.locals.morning.dir, 'device.json', {});
  res.json({ code: 0, data: {} });
});

morningRouter.put('/summary', (req, res) => {
  const now = Date.now();
  const { date, through, wake, restStart, restEnd, covered } = req.body ?? {};
  const today = dateFormat.format(now);
  const yesterday = dateFormat.format(now - DAY);
  const start = Date.parse(date + 'T00:00:00+08:00');
  const inRange = (n: unknown, from: number, to: number) =>
    typeof n === 'number' && Number.isSafeInteger(n) && n >= from && n <= to;
  if ((date !== today && date !== yesterday) || typeof covered !== 'boolean'
    || !inRange(through, start - DAY, Math.min(now + 120_000, start + DAY))
    || (covered && through < start + 5 * 3_600_000)
    || (wake !== null && !inRange(wake, start + 5 * 3_600_000, through))
    || ((restStart === null) !== (restEnd === null))
    || (restStart !== null && (!inRange(restStart, start - 6 * 3_600_000, through)
        || !inRange(restEnd, restStart + 3 * 3_600_000, through) || restEnd !== wake))) {
    res.status(400).json({ code: 1, message: '晨间摘要无效' }); return;
  }
  const { dir } = res.locals.morning;
  const grant = res.locals.grant;
  const name = date + '.json';
  const previous = read(path.join(dir, name));
  const sameDevice = previous?.grant === grant.id;
  if (!sameDevice || previous.through <= through) {
    const beforeTen = now <= start + 10 * 3_600_000;
    const morningWake = beforeTen && wake !== null ? wake : sameDevice ? previous.morningWake : null;
    write(dir, name, { date, through, wake, restStart, restEnd, covered, receivedAt: now, morningWake, grant: grant.id });
  }
  res.json({ code: 0, data: { accepted: true } });
});
