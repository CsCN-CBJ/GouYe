import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, rename, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';
import express, { Router, Request, Response, NextFunction } from 'express';

const MAX_IMAGE_BYTES = 8 * 1024 * 1024;
const PNG = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
const JPEG = Buffer.from([255, 216, 255]);
const beijingTime = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
});

export const screenRecordRouter = Router();

function authorizeDiary(req: Request, res: Response, next: NextFunction) {
  const notesDir = process.env.GOUYE_SCREENSHOT_NOTES_DIR;
  const owner = Number(process.env.GOUYE_SCREENSHOT_OWNER_ID);
  if (!notesDir || !path.isAbsolute(notesDir) || !Number.isSafeInteger(owner) || owner <= 0) {
    res.status(503).json({ code: 1, message: '截图归档尚未启用' });
    return;
  }
  if (req.userId !== owner) {
    res.status(403).json({ code: 1, message: '此账号没有截图归档权限' });
    return;
  }
  res.locals.notesDir = path.resolve(notesDir);
  next();
}

function imageExtension(image: Buffer) {
  if (image.subarray(0, PNG.length).equals(PNG)) return 'png';
  if (image.subarray(0, JPEG.length).equals(JPEG)) return 'jpg';
  if (image.toString('ascii', 0, 4) === 'RIFF' && image.toString('ascii', 8, 12) === 'WEBP') return 'webp';
  return null;
}

screenRecordRouter.post('/:sharedAt', authorizeDiary,
  express.raw({ type: 'application/octet-stream', limit: MAX_IMAGE_BYTES, inflate: false }),
  async (req, res, next) => {
    const sharedAt = Number(req.params.sharedAt);
    if (!/^\d{13}$/.test(req.params.sharedAt) || sharedAt > Date.now() + 86400000) {
      res.status(400).json({ code: 1, message: '截图分享时间无效' });
      return;
    }
    const image: unknown = req.body;
    if (!Buffer.isBuffer(image)) {
      res.status(415).json({ code: 1, message: '请上传图片文件' });
      return;
    }
    const extension = imageExtension(image);
    if (extension === null) {
      res.status(415).json({ code: 1, message: '仅支持 PNG、JPEG 或 WebP 图片' });
      return;
    }

    const parts = Object.fromEntries(beijingTime.formatToParts(sharedAt).map(part => [part.type, part.value]));
    const date = `${parts.year}-${parts.month}-${parts.day}`;
    const clock = `${parts.hour}${parts.minute}${parts.second}`;
    const hash = createHash('sha256').update(image).digest('hex');
    const file = `${clock}-${hash}.${extension}`;
    const relative = `附件/屏幕记录/${date}/${file}`;
    const notesDir: string = res.locals.notesDir;
    try {
      const destination = path.join(notesDir, relative);
      await mkdir(path.dirname(destination), { recursive: true, mode: 0o700 });
      const staging = await mkdtemp(path.join(path.dirname(notesDir), '.gouye-screen-'));
      try {
        const temporary = path.join(staging, 'image');
        await writeFile(temporary, image, { mode: 0o600 });
        await rename(temporary, destination);
      } finally {
        await rm(staging, { recursive: true, force: true });
      }
      res.status(201).json({ code: 0, message: '截图已归档', data: { path: relative } });
    } catch (error) {
      next(error);
    }
  });

screenRecordRouter.use((error: { status?: number }, _req: Request, res: Response, next: NextFunction) => {
  if (error.status === 413) {
    res.status(413).json({ code: 1, message: '图片超过 8 MB' });
    return;
  }
  if (error.status === 415) {
    res.status(415).json({ code: 1, message: '图片请求格式不受支持' });
    return;
  }
  next(error);
});
