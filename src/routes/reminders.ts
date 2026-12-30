import { Router, Request, RequestHandler } from 'express';
import { Prisma, Reminder } from '@prisma/client';
import prisma from '../prisma.js';
import { formatBeijingDateTime, parseLocalDateTime } from '../utils/datetime.js';
import { validatePayload } from '../services/template-validator.js';

export const reminderRouter = Router();
class Invalid extends Error {
  constructor(message: string, readonly status = 400) { super(message); }
}
function route(fn: (req: Request, userId: number) => Promise<unknown>): RequestHandler {
  return async (req, res, next) => {
    try {
      const data = await fn(req, Number(req.userId));
      res.set('Cache-Control', 'no-store').json({ code: 0, data });
    } catch (e) {
      if (e instanceof Invalid) res.status(e.status).json({ code: 1, message: e.message });
      else if (e instanceof Prisma.PrismaClientKnownRequestError && e.code === 'P2002')
        res.status(409).json({ code: 1, message: '已存在，先回查再操作' });
      else next(e);
    }
  };
}
function local(req: Request) {
  return ['::1','127.0.0.1','::ffff:127.0.0.1'].includes(req.socket.remoteAddress ?? '')
    && !req.get('X-Forwarded-Proto') && !req.get('X-Forwarded-For');
}
reminderRouter.use((req,res,next)=>{
  if (local(req) || req.secure || (['127.0.0.1','::1','::ffff:127.0.0.1'].includes(req.socket.remoteAddress ?? '')
        && req.get('X-Forwarded-Proto')==='https')) return next();
  res.status(426).json({code:1,message:'请使用 HTTPS'});
});
function number(value: unknown, min = 0, max = 1000000): number {
  if (typeof value !== 'number' || !Number.isInteger(value) || value < min || value > max)
    throw new Invalid('数值范围不正确');
  return value;
}
function day(value: Date | null) {
  return value && formatBeijingDateTime(value).slice(0,10);
}
function date(value: unknown) {
  if (value == null) return null;
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) throw new Invalid('日期格式应为 YYYY-MM-DD');
  try {
    const parsed = parseLocalDateTime(value);
    if (day(parsed) === value) return parsed;
  } catch { /* reject invalid dates */ }
  throw new Invalid('无效日期');
}
function fields(body: any, allowed: string[]) {
  if (!body || Array.isArray(body) || typeof body !== 'object' || Object.keys(body).some(k=>!allowed.includes(k)))
    throw new Invalid('请检查提交字段');
}
function rule(r: Reminder) {
  return { id:r.id, title:r.title, type:r.type, template_id:r.templateId, interval_days:r.intervalDays,
    start_date:day(r.startDate), due_date:day(r.dueDate), quantity:r.quantity, daily_consumption:r.dailyConsumption,
    threshold:r.threshold, ordered:r.ordered, advance_days:r.advanceDays, remind_time:r.remindTime,
    enabled:r.enabled, updated_at:r.updatedAt.toISOString() };
}
const latest = (userId:number, templateId:number) => prisma.checkin.findFirst({
  where:{userId,templateId,occurredAt:{lte:new Date()}}, orderBy:{occurredAt:'desc'}, select:{occurredAt:true}
});
reminderRouter.get('/',route(async (_,userId)=>{
  const rows=await prisma.reminder.findMany({where:{userId},orderBy:{id:'asc'},
    include:{feedback:{where:{processedAt:null},orderBy:{occurredAt:'desc'},select:{id:true,occurredAt:true}}}});
  return Promise.all(rows.map(async r=>({
    ...rule(r), last_checkin:r.templateId ? (await latest(userId,r.templateId))?.occurredAt ?? null : null,
    pending:r.feedback.map(f=>({id:f.id,occurred_at:f.occurredAt}))
  })));
}));

// The phone reports a button press. Only a local robot request can turn it into a check-in.
reminderRouter.post('/feedback',route(async ({body},userId)=>{
  fields(body,['id','reminder_id','occurred_at','action']);
  const {id,occurred_at:stamp}=body;
  const reminderId=number(body.reminder_id,1);
  if (body.action!=='completed' || typeof id!=='string' || !/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/.test(id)
    || typeof stamp!=='string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|\+08:00)$/.test(stamp))
    throw new Invalid('仅支持带时间和唯一编号的完成反馈');
  date(stamp.slice(0,10));
  const occurredAt=new Date(stamp);
  if (!Number.isFinite(+occurredAt) || +occurredAt>Date.now()+300000) throw new Invalid('完成时间无效');
  const r=await prisma.reminder.findFirst({where:{id:reminderId,userId}});
  if (!r) throw new Invalid('提醒不存在',404);
  const old=await prisma.reminderFeedback.findUnique({where:{id}});
  if (old) {
    if (old.reminderId!==reminderId || +old.occurredAt!==+occurredAt) throw new Invalid('反馈编号冲突',409);
    return {id};
  }
  if (!r.enabled || r.type!=='cycle' || !r.templateId) throw new Invalid('此提醒不能提交打卡',409);
  await prisma.reminderFeedback.create({data:{id,reminderId,occurredAt}});
  return {id};
}));

reminderRouter.use((req,res,next)=>{
  if (local(req)) return next();
  res.status(403).json({code:1,message:'仅限本机管理'});
});
async function write(userId:number, body:any, old?:Reminder) {
  fields(body,['title','type','template_id','interval_days','start_date','due_date','quantity','daily_consumption',
    'threshold','ordered','advance_days','remind_time','enabled','updated_at']);
  const b={enabled:false, ordered:false, daily_consumption:1, threshold:3, advance_days:0, remind_time:'23:00',
    ...(old ? rule(old) : {}), ...body};
  if (typeof b.title!=='string' || !b.title.trim() || b.title.length>60 || /[\r\n]/.test(b.title)
    || !['cycle','stock','date'].includes(b.type) || typeof b.enabled!=='boolean' || typeof b.ordered!=='boolean'
    || typeof b.remind_time!=='string' || !/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(b.remind_time))
    throw new Invalid('检查名称、类型、启用状态和提醒时间');
  if (old && (old.type!==b.type || (old.templateId && old.templateId!==b.template_id)))
    throw new Invalid('不能改变类型或已绑定模板，请另建规则');
  const cycle=b.type==='cycle', stock=b.type==='stock';
  const templateId=b.template_id==null ? null : number(b.template_id,1);
  const startDate=date(b.start_date), dueDate=date(b.due_date);
  const intervalDays=b.interval_days==null ? null : number(b.interval_days,1,36500);
  const quantity=b.quantity==null ? null : number(b.quantity);
  const advanceDays=number(b.advance_days,0,36500);
  if ((!cycle && (templateId || intervalDays)) || (!stock && (quantity!=null || b.ordered))
    || (b.type!=='date' && dueDate) || (b.type==='date' && startDate) || (stock && advanceDays))
    throw new Invalid('类型与字段不匹配');
  if (templateId) {
    const t=await prisma.checkinTemplate.findFirst({where:{userId,id:templateId}});
    if (!t || !validatePayload(JSON.parse(t.fieldsSchema),{}).ok)
      throw new Invalid('请选择本账号下无必填项的打卡模板');
  }
  if (cycle && (!intervalDays || advanceDays>=intervalDays || (b.enabled && (!templateId || (!startDate && !(await latest(userId,templateId)))))))
    throw new Invalid('周期需大于提前天数，启用前需关联模板并有起算日或打卡');
  if (stock && b.enabled && (quantity==null || !startDate)) throw new Invalid('启用前需提供库存和核对日期');
  if (b.enabled && b.type==='date' && !dueDate) throw new Invalid('缺少到期日');
  const data={title:b.title.trim(), type:b.type, templateId, startDate, dueDate, intervalDays, quantity,
    advanceDays, dailyConsumption:number(b.daily_consumption,1),threshold:number(b.threshold),
    ordered:b.ordered, remindTime:b.remind_time,enabled:b.enabled};
  if (!old) return rule(await prisma.reminder.create({data:{userId,...data}}));
  if (body.updated_at!==old.updatedAt.toISOString()) throw new Invalid('版本已变化，请回查',409);
  const result=await prisma.reminder.updateMany({where:{id:old.id,userId,updatedAt:old.updatedAt},
    data:{...data,updatedAt:new Date(Math.max(Date.now(),+old.updatedAt+1))}});
  if (!result.count) throw new Invalid('版本已变化，请回查',409);
  return rule(await prisma.reminder.findUniqueOrThrow({where:{id:old.id}}));
}
reminderRouter.post('/',route((req,userId)=>write(userId,req.body)));
reminderRouter.put('/:id',route(async (req,userId)=>{
  const old=await prisma.reminder.findFirst({where:{id:number(Number(req.params.id),1),userId}});
  if (!old) throw new Invalid('提醒不存在',404);
  return write(userId,req.body,old);
}));

reminderRouter.put('/feedback/:id',route(async (req,userId)=>{
  fields(req.body,['action','checkin_id']);
  const {action,checkin_id}=req.body;
  if (!['record','link'].includes(action)) throw new Invalid('请选择 record 或 link');
  return prisma.$transaction(async tx=>{
    const f=await tx.reminderFeedback.findFirst({where:{id:req.params.id as string,reminder:{userId}},
      include:{reminder:{include:{template:true}}}});
    if (!f) throw new Invalid('未找到反馈',404);
    if (f.processedAt) return {id:f.id,checkin_id:f.checkinId};
    const template=f.reminder.template;
    if (!template || template.userId!==userId) throw new Invalid('请核对模板');
    const start=parseLocalDateTime(day(f.occurredAt)!);
    const where={userId,templateId:template.id,occurredAt:{gte:start,lt:new Date(+start+86400000)}};
    let checkinId:number;
    if (action==='link') {
      checkinId=number(checkin_id,1,2147483647);
      if (!await tx.checkin.findFirst({where:{...where,id:checkinId}})) throw new Invalid('请选择当天同模板的打卡');
    } else {
      if (await tx.checkin.findFirst({where})) throw new Invalid('当天有同类打卡，核实后使用 link',409);
      if (!validatePayload(JSON.parse(template.fieldsSchema),{}).ok) throw new Invalid('模板需要额外字段');
      const mark=await tx.checkin.create({data:{userId,templateId:template.id,occurredAt:f.occurredAt,
        payload:'{}',createdAt:new Date(),updatedAt:new Date()}});
      checkinId=mark.id;
    }
    await tx.reminderFeedback.update({where:{id:f.id},data:{checkinId,processedAt:new Date()}});
    return {id:f.id,checkin_id:checkinId};
  });
}));
