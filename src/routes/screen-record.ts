import { createHash } from 'node:crypto';
import { link, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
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

function authorizeUpload(req: Request, res: Response, next: NextFunction) {
  const attachmentsDir = process.env.GOUYE_SCREENSHOT_ATTACHMENTS_DIR;
  const owner = Number(process.env.GOUYE_SCREENSHOT_OWNER_ID);
  if (!attachmentsDir || !path.isAbsolute(attachmentsDir) || !Number.isSafeInteger(owner) || owner <= 0) {
    res.status(503).json({ code: 1, message: '截图归档尚未启用' });
    return;
  }
  if (req.userId !== owner) {
    res.status(403).json({ code: 1, message: '此账号没有截图归档权限' });
    return;
  }
  res.locals.attachmentsDir = path.resolve(attachmentsDir);
  next();
}

function imageExtension(image: Buffer) {
  if (image.subarray(0, PNG.length).equals(PNG)) return 'png';
  if (image.subarray(0, JPEG.length).equals(JPEG)) return 'jpg';
  if (image.toString('ascii', 0, 4) === 'RIFF' && image.toString('ascii', 8, 12) === 'WEBP') return 'webp';
  return null;
}

// Concurrent retries share one write. Keep receipts outside the dated attachment folders.
const uploads = new Map<string, Promise<string>>();

async function archive(root: string, key: string, image: Buffer, extension: string, received: number) {
  const receipts = path.join(root, '.app-receipts');
  const receipt = path.join(receipts, key);
  try {
    return await readFile(receipt, 'utf8');
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error;
  }
  const parts = Object.fromEntries(beijingTime.formatToParts(received).map(p => [p.type, p.value]));
  const day = `app/${parts.year}-${parts.month}-${parts.day}`;
  const clock = parts.hour + parts.minute + parts.second;
  await mkdir(path.join(root, day), { recursive: true, mode: 0o700 });
  await mkdir(receipts, { recursive: true, mode: 0o700 });
  const staging = await mkdtemp(path.join(receipts, 'tmp-'));
  try {
    const temp = path.join(staging, 'image');
    await writeFile(temp, image, { mode: 0o600 });
    for (let n = 0; ; n++) {
      const relative = `${day}/${clock}${n ? '-' + n : ''}.${extension}`;
      const dest = path.join(root, relative);
      try {
        // Publish a complete image without overwriting another upload in the same second.
        await link(temp, dest);
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code === 'EEXIST') continue;
        throw error;
      }
      try {
        const record = path.join(staging, 'receipt');
        await writeFile(record, relative, { mode: 0o600 });
        await link(record, receipt);
        return relative;
      } catch (error) {
        await rm(dest);
        if ((error as NodeJS.ErrnoException).code !== 'EEXIST') throw error;
        return readFile(receipt, 'utf8');
      }
    }
  } finally {
    await rm(staging, { recursive: true, force: true });
  }
}

screenRecordRouter.post('/:sharedAt', authorizeUpload,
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

    const key = sharedAt + '-' + createHash('sha256').update(image).digest('hex');
    try {
      let pending = uploads.get(key);
      if (!pending) {
        pending = archive(res.locals.attachmentsDir, key, image, extension, Date.now())
          .finally(() => uploads.delete(key));
        uploads.set(key, pending);
      }
      const relative = await pending;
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
