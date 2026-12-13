import { authMiddleware } from '../middleware/auth.js';
import { formatBeijingDateTime, parseLocalDateTime } from '../utils/datetime.js';

import { Router } from 'express';
import { Prisma } from '@prisma/client';
import prisma from '../prisma.js';
import { authorizeDeviceLogs } from '../middleware/usageSync.js';

const week = 7 * 86400000;
const kinds = new Set(['version', 'open', 'device', 'access', 'switch', 'schedule', 'task',
  'background', 'stop', 'collect', 'gap', 'skip', 'error', 'sync', 'upload']);
const uuid = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/;

export const usageLogs = Router();

usageLogs.post('/devices/:deviceId/logs', authorizeDeviceLogs, async (req, res, next) => {
  const rows: unknown = req.body?.entries;
  const now = Date.now();
  const received = new Date(now);
  if (!Array.isArray(rows) || !rows.length || rows.length > 100 || rows.some(r =>
    !r || typeof r.id !== 'string' || !uuid.test(r.id) ||
    typeof r.version !== 'string' || !/^\d+(?:\.\d+){0,3}$/.test(r.version) || r.version.length > 24 ||
    !Number.isSafeInteger(r.at) || r.at <= 0 || r.at > now + 120000 || !kinds.has(r.kind) ||
    typeof r.detail !== 'string' || !/^[\u4e00-\u9fff0-9 ·.：:，、-]{1,160}$/u.test(r.detail)
  )) {
    res.status(400).json({ code: 1, message: '运行日志格式错误' });
    return;
  }
  // Retrying after a lost response must not change the original receipt time.
  const values = rows.filter(r => r.at >= now - week).map(r => Prisma.sql`(
    ${req.userId!}, ${req.params.deviceId}, ${r.id}, ${new Date(r.at)},
    ${received}, ${r.version}, ${r.kind}, ${r.detail}
  )`);
  try {
    if (values.length) {
      await prisma.$transaction([
        prisma.$executeRaw`DELETE FROM app_run_logs WHERE occurred_at < ${now - week}`,
        prisma.$executeRaw`INSERT INTO app_run_logs
        (user_id, device_id, event_id, occurred_at, received_at, version, kind, detail)
        VALUES ${Prisma.join(values)} ON CONFLICT(user_id,device_id,event_id) DO NOTHING`,
      ]);
    }
    res.json({ code: 0, data: { accepted: rows.length, last: rows[rows.length - 1].id } });
  } catch (error) { next(error); }
});

usageLogs.get('/devices/:deviceId/logs', authMiddleware, async (req, res, next) => {
  const today = formatBeijingDateTime(new Date()).slice(0, 10);
  const { from = today, to = today, kind } = req.query;
  function validDate(value: unknown): value is string {
    if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
    try { return formatBeijingDateTime(parseLocalDateTime(value)).startsWith(value); }
    catch { return false; }
  }
  if (!uuid.test(req.params.deviceId) || !validDate(from) || !validDate(to) || from > to ||
      (kind !== undefined && (typeof kind !== 'string' || !kinds.has(kind))) ||
      Object.keys(req.query).some(k => !['from','to','kind'].includes(k))) {
    res.status(400).json({ code: 1, message: '设备、日期或日志类型无效' });
    return;
  }
  try {
    const start = Math.max(Date.now() - week, parseLocalDateTime(from).getTime());
    const end = parseLocalDateTime(to).getTime() + 86400000;
    const rows = await prisma.$queryRaw<Array<{ occurred_at: Date; received_at: Date; version: string; kind: string; detail: string }>>`
      SELECT occurred_at, received_at, version, kind, detail FROM app_run_logs
      WHERE user_id = ${Number(req.userId)} AND device_id = ${req.params.deviceId}
        AND occurred_at >= ${start} AND occurred_at < ${end}
        ${kind ? Prisma.sql`AND kind = ${kind}` : Prisma.empty}
      ORDER BY occurred_at, rowid`;
    res.json({ code: 0, data: rows.map(row => ({ ...row,
      occurred_at: formatBeijingDateTime(new Date(row.occurred_at)),
      received_at: formatBeijingDateTime(new Date(row.received_at)) })) });
  } catch (error) { next(error); }
});
