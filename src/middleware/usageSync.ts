import { createHmac, randomUUID } from 'node:crypto';
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { NextFunction, Request, Response } from 'express';
import jwt from 'jsonwebtoken';
import { authMiddleware } from './auth.js';

const audience = 'gouye-usage-upload';
const devicePattern = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/;
interface Grant { id: string; device: string }
function config() {
  const owner = Number(process.env.GOUYE_SCREENSHOT_OWNER_ID);
  const dir = process.env.GOUYE_MORNING_DIR;
  const secret = process.env.JWT_SECRET_KEY;
  if (!dir || !path.isAbsolute(dir) || !secret || !Number.isSafeInteger(owner) || owner <= 0) return null;
  return { owner, dir, file: path.join(dir, 'usage-device.json'),
    key: createHmac('sha256', secret).update(audience + ':v1').digest() };
}
function revokeOrStore(settings: NonNullable<ReturnType<typeof config>>, grant: Grant | Record<string, never>) {
  mkdirSync(settings.dir, { recursive: true, mode: 0o700 });
  const temp = path.join(settings.dir, '.' + randomUUID());
  writeFileSync(temp, JSON.stringify(grant) + '\n', { mode: 0o600, flag: 'wx' });
  renameSync(temp, settings.file);
}
function findGrant(req: Request, settings: NonNullable<ReturnType<typeof config>>): Grant | null {
  const header = req.get('Authorization');
  if (!header?.startsWith('Bearer ')) return null;
  try {
    const claims = jwt.verify(header.slice(7), settings.key, { audience, algorithms: ['HS256'] }) as jwt.JwtPayload;
    const grant = JSON.parse(readFileSync(settings.file, 'utf8')) as Grant;
    if (typeof grant.id === 'string' && typeof grant.device === 'string' &&
        claims.id === grant.id && claims.device === grant.device) return grant;
  } catch { /* Invalid, expired or revoked credential. */ }
  return null;
}

export function registerUsageSync(req: Request, res: Response) {
  const settings = config();
  if (!settings) { res.status(503).json({ code: 1, message: '时间记录自动同步尚未启用' }); return; }
  if (req.userId !== settings.owner) { res.status(403).json({ code: 1, message: '仅指定账号可启用自动同步' }); return; }
  const device = req.body?.device;
  if (typeof device !== 'string' || !devicePattern.test(device)) {
    res.status(400).json({ code: 1, message: '设备标识无效' }); return;
  }
  const grant = { id: randomUUID(), device };
  const token = jwt.sign(grant, settings.key, { audience, expiresIn: '180d', algorithm: 'HS256' });
  revokeOrStore(settings, grant);
  res.json({ code: 0, data: { token } });
}

export function revokeUsageSync(req: Request, res: Response) {
  const settings = config();
  if (!settings || !findGrant(req, settings)) {
    res.status(401).json({ code: 1, message: '时间记录同步凭证已失效' }); return;
  }
  revokeOrStore(settings, {});
  res.json({ code: 0, data: {} });
}

export function authorizeUsageWrite(req: Request, res: Response, next: NextFunction) {
  const settings = config();
  const grant = settings && findGrant(req, settings);
  if (!settings || !grant) { authMiddleware(req, res, next); return; }
  if (req.params.deviceId !== grant.device || req.body?.timeline === undefined) {
    res.status(403).json({ code: 1, message: '该凭证仅用于本机时间线同步' }); return;
  }
  req.userId = settings.owner;
  next();
}

// Diagnostics are write-only for the enrolled phone. Account tokens alone do not grant access.
export function authorizeDeviceLogs(req: Request, res: Response, next: NextFunction) {
  const settings = config();
  const grant = settings && findGrant(req, settings);
  if (!settings || !grant) {
    res.status(401).json({ code: 1, message: '需要有效的时间同步授权' });
    return;
  }
  if (req.params.deviceId !== grant.device) {
    res.status(403).json({ code: 1, message: '仅允许上传本设备日志' });
    return;
  }
  req.userId = settings.owner;
  next();
}
