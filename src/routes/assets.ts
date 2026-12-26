import {activity, identity, itemKey, type Evidence, type Position} from './asset-activity.js';
import { isDeepStrictEqual } from 'node:util';
import { createHash } from 'node:crypto';
import { Router, Request, Response, NextFunction } from 'express';
import { Prisma } from '@prisma/client';
import prisma from '../prisma.js';
import { parseLocalDateTime } from '../utils/datetime.js';

export const assetRouter = Router();
type Db = Prisma.TransactionClient;
type Row = Record<string, any>;
type Amount = string | null;
type Allocation = { category: string; amount: string; holding_profit: Amount; total_profit: Amount };
type Snapshot = Evidence & {
  account_id?: number; name: string; total: Amount; liability: Amount; as_of: string | null; note: string | null;
  holding_profit: Amount; total_profit: Amount; allocations: Allocation[];
};
type Account = {
  account_id?: number; name: string; type: string; institution: string | null; platform: string | null;
  currency: string; start: string; end: string | null;
};
type Category = { name: string; color: string; sort: number; active: boolean };
const defaults: Category[] = ['货币','债基理财','红利产品','激进产品'].map((name, i) => ({
  name, color: ['#419579','#8ccfc3','#87aae0','#f2b372'][i], sort: i, active: true,
}));
class Invalid extends Error {}
function check(ok: unknown, message: string): asserts ok {
  if (!ok) throw new Invalid(message);
}
function fields(item: Row, allowed: string) {
  check(item && typeof item === 'object' && !Array.isArray(item), '参数应为对象');
  for (const key of Object.keys(item)) check(allowed.split(' ').includes(key), '未知字段 ' + key);
}
function text(value: unknown, max = 60) {
  check(typeof value === 'string' && value.trim() && value.length <= max, '名称或文字格式错误');
  return value.trim();
}
function day(value: unknown) {
  const d = text(value);
  check(/^\d{4}-\d{2}-\d{2}$/.test(d) && Number.isFinite(Date.parse(d)) &&
    new Date(d).toISOString().slice(0, 10) === d, '日期应为有效的 YYYY-MM-DD');
  return d;
}
function amount(value: unknown, signed = false) {
  check((typeof value === 'string' || typeof value === 'number') && /^-?\d{1,11}(\.\d{1,2})?$/.test(String(value))
    && (signed || Number(value) >= 0), '金额必须有效，最多两位小数，仅盈亏可为负');
  return new Prisma.Decimal(value).toFixed(2);
}
function sum(values: string[]) {
  return values.reduce((v, x) => v.plus(x), new Prisma.Decimal(0)).toFixed(2);
}
function difference(a: string, b: string) { return new Prisma.Decimal(a).minus(b).toFixed(2); }
function uniqueRows(input: unknown, key: string): Row[] {
  check(Array.isArray(input), '请提供数组');
  const keys = input.map(i => text(i?.[key]));
  check(new Set(keys).size === keys.length, '重复的账户或分类，请合并后核对');
  return input;
}
function profits(a: Row) {
  return { holding_profit: a.holding_profit == null ? null : amount(a.holding_profit, true),
    total_profit: a.total_profit == null ? null : amount(a.total_profit, true) };
}
function active(a: Account, date: string) { return a.start <= date && (!a.end || date < a.end); }
function sortCategories(a: Category, b: Category) { return a.sort - b.sort || a.name.localeCompare(b.name); }
async function config(db: Db, userId: number) {
  const accounts = await db.assetAccount.findMany({ where: { userId }, orderBy: { id: 'asc' } });
  const categories = await db.assetCategory.findMany({ where: { userId }, orderBy: { id: 'asc' } });
  return {
    accounts: accounts.map(({id,userId,...a}) => ({account_id: id, ...a})),
    categories: categories.length ? categories.map(({id,userId,...c}) => c).sort(sortCategories) : [...defaults],
  };
}
async function history(db: Db, userId: number, from?: string, to?: string) {
  const rows = await db.assetSnapshot.findMany({
    where: { account: {userId}, date: {gte: from, lte: to} },
    include: {account: true, allocations: {include: {category: true}, orderBy: {categoryId: 'asc'}}},
    orderBy: [{date: 'asc'}, {accountId: 'asc'}],
  });
  const byDate = new Map<string, Snapshot[]>();
  for (const r of rows) {
    const list = byDate.get(r.date) ?? [];
    const positions: Position[] = r.allocations.filter(i => i.productName !== null).map(i => ({
      product_name:i.productName!, product_code:i.productCode, closed_on:i.closedOn, event_key:i.eventKey,
      category:i.category.name, amount:i.amount.toFixed(2), holding_profit:i.holdingProfit?.toFixed(2) ?? null,
      total_profit:i.totalProfit?.toFixed(2) ?? null, quantity:i.quantity?.toFixed() ?? null,
      realized_profit:i.realizedProfit?.toFixed(2) ?? null,
    })).sort((a,b) => itemKey(a).localeCompare(itemKey(b)));
    list.push({...(r.positionsComplete ? {positions_complete:true} : {}),
      ...(r.tradeCount !== null ? {trades:{from:r.tradesFrom!,to:r.tradesTo!,count:r.tradeCount}} : {}),
      ...(positions.length ? {positions} : {}), account_id: r.accountId, name: r.account.name, total: r.total?.toFixed(2) ?? null, liability: r.liability?.toFixed(2) ?? null,
      as_of: r.asOf?.toISOString() ?? null, note: r.note,
      holding_profit: r.holdingProfit?.toFixed(2) ?? null, total_profit: r.totalProfit?.toFixed(2) ?? null,
      allocations: r.allocations.filter(i => !i.productName).map(i => ({category: i.category.name, amount: i.amount.toFixed(2),
        holding_profit: i.holdingProfit?.toFixed(2) ?? null, total_profit: i.totalProfit?.toFixed(2) ?? null}))});
    byDate.set(r.date, list);
  }
  return byDate;
}
function profitSummary(rows: {holding_profit: Amount; total_profit: Amount}[]) {
  function metric(key: 'holding_profit' | 'total_profit') {
    const known = rows.map(r => r[key]).filter((v): v is string => v != null);
    return { known_sum: known.length ? sum(known) : null, known: known.length, count: rows.length };
  }
  return {holding_profit: metric('holding_profit'), total_profit: metric('total_profit')};
}
function summary(date: string, accounts: Account[], categories: Category[], snapshots: Snapshot[]) {
  const expected = accounts.filter(a => active(a, date));
  return [...new Set(expected.map(a => a.currency))].map(currency => {
    const names = expected.filter(a => a.currency === currency).map(a => a.name).sort();
    const rows = snapshots.filter(r => names.includes(r.name));
    const missing = names.filter(n => !rows.some(r => r.name === n && r.total !== null));
    const total = sum(rows.map(r => r.total ?? '0'));
    const debts = rows.filter(r => r.liability != null);
    const liability = debts.length ? sum(debts.map(r => r.liability!)) : null;
    const allocations = rows.flatMap(r => positionTotals(r).rows);
    const groups = categories.map(c => {
      const items = allocations.filter(i => i.category === c.name);
      return {category: c.name, amount: sum(items.map(i => i.amount)), ...profitSummary(items), count: items.length};
    }).filter(g => g.count);
    return {currency, accounts: names, missing, complete: !missing.length,
      known_assets: rows.some(r => r.total != null) ? total : null, total: missing.length ? null : total,
      known_liability: liability, net_after_known_debt: missing.length ? null : difference(total, liability ?? '0'),
      unclassified: difference(total, sum(groups.map(g => g.amount))), groups, ...profitSummary(rows)};
  });
}

function positionTotals(s: Snapshot) {
  const rows = [...s.allocations];
  const details = (s.positions ?? []).filter(p => !p.closed_on);
  const gaps: {category:string; remaining:string}[] = [];
  for (const category of new Set(details.map(p => p.category))) {
    const group = details.filter(p => p.category === category);
    const value = sum(group.map(p => p.amount));
    const aggregate = rows.find(a => a.category === category);
    if (aggregate) {
      const remaining = difference(aggregate.amount, value);
      check(Number(remaining) >= 0, category + '明细超过分类总额 ' + remaining.slice(1) + '，请查重');
      if (Number(remaining)) gaps.push({category,remaining});
    } else {
      const profit = profitSummary(group);
      rows.push({category, amount:value,
        holding_profit:profit.holding_profit.known === group.length ? profit.holding_profit.known_sum : null,
        total_profit:profit.total_profit.known === group.length ? profit.total_profit.known_sum : null});
    }
  }
  const gap = s.total === null ? null : difference(s.total, sum(rows.map(a => a.amount)));
  check(!rows.length || (gap !== null && Number(gap) >= 0),
    s.name + (gap === null ? '缺少总额' : '分类合计超过总额 ' + gap.slice(1) + '，请查重'));
  return {rows,gap,gaps};
}

function parseEvidence(row: Row, old: Snapshot | undefined, categories: Category[], date: string,
                       earlier: Map<string,Snapshot>): Evidence {
  const result: Evidence = {};
  const complete = row.positions_complete ?? old?.positions_complete ?? false;
  check(typeof complete === 'boolean','请注明持仓列表是否完整');
  if (complete) result.positions_complete = true;
  if (row.trades === undefined && old?.trades) result.trades = old.trades;
  if (row.trades != null) {
    fields(row.trades,'from to count');
    const {from,to,count} = row.trades;
    check(day(from) <= day(to) && to <= date && Number.isSafeInteger(count) && count >= 0 && count < 2147483648,
      '成交汇总需提供实际起止日期及非负整数笔数');
    result.trades = {from:day(from),to:day(to),count};
  }
  const past = [...earlier.values()].reverse().flatMap(s => s.positions ?? []);
  const items = new Map((old?.positions ?? []).map(p => [itemKey(p),p]));
  const seen = new Set<string>();
  const patches = row.positions === undefined ? [] : row.positions;
  check(Array.isArray(patches),'positions 应为数组');
  for (const patch of patches) {
    fields(patch,'product_name product_code category amount quantity holding_profit total_profit closed_on realized_profit event_key remove');
    const product_name = text(patch.product_name);
    const product_code = patch.product_code == null ? null : text(patch.product_code).toUpperCase();
    const closed_on = patch.closed_on == null ? null : day(patch.closed_on);
    const event_key = patch.event_key == null ? null : text(patch.event_key);
    check(!closed_on || closed_on <= date, '清仓日期晚于核对日');
    check(closed_on || (!event_key && patch.realized_profit == null),'已实现盈亏需提供清仓日期');
    const key = itemKey({product_name,product_code,closed_on,event_key});
    check(!seen.has(key),'同一标的或清仓事件重复，请核对');
    seen.add(key);
    const prior = items.get(key);
    if (patch.remove !== undefined) {
      check(patch.remove === true && prior,'只能明确移除本次已有标的');
      items.delete(key);
      continue;
    }
    const related = past.find(p => identity(p) === identity({product_name,product_code}));
    check(!related || related.product_name === product_name || patch.category !== undefined,
      '同一代码的历史名称不同，先核对身份与分类');
    const category = text(patch.category ?? prior?.category ?? related?.category ?? productNameError(product_name));
    check(categories.some(c => c.name === category && (prior?.category === category || c.active)), '标的分类不存在或已停用');

    const r = {...prior,...patch};
    const value = amount(r.amount ?? (closed_on ? 0 : undefined));
    const quantity = r.quantity == null ? null : String(r.quantity);
    check(quantity === null || (/^\d{1,11}(\.\d{1,6})?$/.test(quantity) && Number(quantity)>0), '持有数量需大于零，最多六位小数');
    check(!closed_on || (value === '0.00' && quantity == null && r.holding_profit == null && r.total_profit == null),
      '清仓金额应为零，盈亏单独填 realized_profit');
    check(![...items.values()].some(p => !closed_on && !p.closed_on && p.product_name === product_name
      && (!product_code || !p.product_code) && itemKey(p) !== key), '同名标的缺少代码，请先核对身份');
    const item = {product_name,product_code,closed_on,event_key,category,amount:value,...profits(r),
      quantity:quantity === null ? null : new Prisma.Decimal(quantity).toFixed(),
      realized_profit:r.realized_profit == null ? null : amount(r.realized_profit,true)};
    if (prior && prior.product_name !== product_name) {
      throw new Invalid('同一代码的标的名称发生变化，请先核对');
    }
    items.set(key,item);
  }
  if (items.size) result.positions = [...items.values()].sort((a,b) => itemKey(a).localeCompare(itemKey(b)));
  return result;
}
function productNameError(name: string): never {
  throw new Invalid(name + ' 没有可复用的历史分类，请核对分类');
}

function parseSnapshot(row: Row, old: Snapshot | undefined, categories: Category[],
                       date:string, earlier:Map<string,Snapshot>): Snapshot {
  // Patch only the supplied fields of this account on this date.
  const r: Row = {...old, ...row};
  const total = r.total == null ? null : amount(r.total);
  const liability = r.liability == null ? null : amount(r.liability);
  check(total !== null || liability !== null, '请提供账户总资产或负债');
  const byCategory = new Map(old?.allocations.map(a => [a.category, a]));
  const removals = row.remove_categories === undefined ? [] : row.remove_categories;
  check(Array.isArray(removals), 'remove_categories 应为分类名称列表');
  const removed = new Set<string>();
  for (const entry of removals) {
    const name = text(entry);
    check(byCategory.delete(name), '仅可删除当日已有分类，不能重复删除：' + name);
    removed.add(name);
  }
  for (const patch of uniqueRows(row.allocations === undefined ? [] : row.allocations, 'category')) {
    fields(patch, 'category amount holding_profit total_profit');
    const category = text(patch.category);
    check(!removed.has(category), '同一分类不能同时更新和删除：' + category);
    const prior = byCategory.get(category);
    check(prior || categories.some(c => c.name === category && c.active), '分类不存在或已停用：' + category);
    const merged = {...prior, ...patch};
    byCategory.set(category, {category, amount: amount(merged.amount), ...profits(merged)});
  }
  const allocations = [...byCategory.values()].sort((a,b) => a.category.localeCompare(b.category));
  let asOf = null;
  if (r.as_of != null) {
    day(text(r.as_of).slice(0,10));
    try { asOf = parseLocalDateTime(r.as_of).toISOString(); }
    catch { throw new Invalid('截至时间无效'); }
  }
  return {account_id: r.account_id, name: text(r.name), total, liability, as_of: asOf, note: r.note == null ? null : text(r.note, 300),
    ...profits(r), allocations,
    ...parseEvidence(row,old,categories,date,earlier)};
}

function accountHistory(days: Map<string,Snapshot[]>, date: string, name:string) {
  const result = new Map<string,Snapshot>();
  for (const [d,rows] of days) {
    const row = rows.find(s => s.name === name);
    if (d < date && row) result.set(d,row);
  }
  return result;
}

function reviewChecks(days:Map<string,Snapshot[]>, date:string, rows:Snapshot[]) {
  return rows.map(row => {
    const earlier = accountHistory(days,date,row.name);
    const {gap,gaps} = positionTotals(row);
    const relevant = row.positions || row.positions_complete || row.trades ||
      [...earlier.values()].some(s => s.positions || s.positions_complete || s.trades);
    return {name:row.name,unclassified:gap,unallocated_in_category:gaps,
      ...(relevant ? {activity:activity(date,row,earlier)} : {})};
  });
}

async function prepare(db: Db, userId: number, input: Row) {
  fields(input, 'date accounts categories');
  const date = day(input.date);
  const before = await config(db, userId);
  const categories = [...before.categories];
  for (const item of uniqueRows(input.categories ?? [], 'name')) {
    fields(item, 'name color sort active');
    const name = text(item.name);
    check(name !== '未分类', '未分类由系统计算');
    const at = categories.findIndex(c => c.name === name);
    const c: Category = {...(categories[at] ?? {active: true, sort: categories.length}), ...item, name};
    check(typeof c.color === 'string' && /^#[0-9a-fA-F]{6}$/.test(c.color) && typeof c.active === 'boolean' &&
      Number.isInteger(c.sort) && Math.abs(c.sort) < 100000, '分类需要 #RRGGBB 颜色、整数排序和有效状态');
    categories[at < 0 ? categories.length : at] = c;
  }
  categories.sort(sortCategories);
  const accounts: Account[] = [...before.accounts];
  const days = await history(db,userId);
  const original = days.get(date) ?? [];
  const snapshots = [...original];
  const changes: {name:string; account:Account; snapshot?:Snapshot}[] = [];
  const entries = input.accounts ?? [];
  check(Array.isArray(entries), 'accounts 应为数组');
  const resolved = entries.map(row => {
    fields(row, 'account_id name type institution platform currency end total liability holding_profit total_profit as_of note allocations remove_categories positions positions_complete trades');
    if (row.account_id === undefined) return row;
    const known = before.accounts.find(a => a.account_id === row.account_id);
    check(known, '账户编号无效，请重新查询 config');
    check(row.name === undefined || text(row.name) === known.name, '账户编号与名称不一致，请核对后仅传编号');
    return {...row, name: known.name};
  });
  for (const row of uniqueRows(resolved, 'name')) {
    const name = text(row.name);
    check(!/\d{12,}/.test(name.replace(/[ -]/g,'')), '仅使用账户别名');
    const pos = accounts.findIndex(a => a.name === name);
    const prev = accounts[pos];
    const currency = text(row.currency ?? prev?.currency ?? 'CNY');
    check(/^[A-Z]{3}$/.test(currency) && (!prev || prev.currency === currency), '币种无效或与已有账户不同');
    const end = row.end === undefined ? prev?.end ?? null : row.end === null ? null : day(row.end);
    const i = snapshots.findIndex(s => s.name === name);
    const old = snapshots[i];
    const hasSnapshot = ['total','liability','allocations','remove_categories','positions','positions_complete','trades','holding_profit','total_profit','as_of','note'].some(k => k in row);
    check(prev || row.type, '新增账户需要 type 和首次快照');
    check(prev || hasSnapshot, '新增账户需要首次快照');
    const account: Account = {account_id: prev?.account_id, name, type: text(row.type ?? prev.type), currency,
      institution: row.institution === undefined ? prev?.institution ?? null : text(row.institution),
      platform: row.platform === undefined ? prev?.platform ?? null : text(row.platform),
      start: !prev || (hasSnapshot && date < prev.start) ? date : prev.start, end};
    if (end) {
      check(end > account.start && !(await db.assetSnapshot.findFirst({where:{account:{userId,name},date:{gte:end}}})),
        '停用日期不能覆盖已有快照');
    }
    accounts[pos < 0 ? accounts.length : pos] = account;
    let snapshot;
    if (hasSnapshot) {
      check(active(account, date), '该日期账户已停用');
      const earlier = accountHistory(days,date,name);
      const next = parseSnapshot({...row, account_id: prev?.account_id}, old, categories,date,earlier);
      for (const p of next.positions ?? []) {
        if (!p.closed_on) continue;
        for (const [d,list] of days) {
          if (d !== date && list.find(s => s.name === name)?.positions?.some(q => itemKey(q) === itemKey(p))) {
            throw new Invalid('清仓已在 ' + d + ' 登记，请在原记录补充');
          }
        }
      }
      snapshots[i < 0 ? snapshots.length : i] = next;
      if (!old || !isDeepStrictEqual({...old, allocations:[...old.allocations].sort((a,b) => a.category.localeCompare(b.category))}, next)) snapshot = next;
    }
    if (snapshot || !isDeepStrictEqual(prev, account)) changes.push({name,account,snapshot});
  }
  check(changes.length || input.accounts?.length || input.categories?.length, '未提供账户或分类');
  const categoryChanges = categories.filter(c => {
    const previous = before.categories.find(x => x.name === c.name);
    return !previous || previous.active !== c.active || previous.color !== c.color || previous.sort !== c.sort;
  });
  const checks = reviewChecks(days,date,snapshots);
  const preview = {date, changes, category_changes: categoryChanges,
    previous_accounts: before.accounts.filter(a => changes.some(x => x.name === a.name)),
    previous: original.filter(s => changes.some(x => x.name === s.name)),
    summary: summary(date, accounts, categories, snapshots)};
  const review = createHash('sha256').update(JSON.stringify({userId,before,original,preview,...(checks.some(c => c.activity) ? {checks} : {})})).digest('hex');
  return {preview, review, categories, checks};
}

async function save(db: Db, userId: number, plan: Awaited<ReturnType<typeof prepare>>) {
  const {preview, categories} = plan;
  if (!preview.changes.length && !preview.category_changes.length) return;
  const ids = new Map<string,number>();
  for (const c of categories) {
    const row = await db.assetCategory.upsert({where:{userId_name:{userId,name:c.name}},
      create:{userId,...c}, update:c});
    ids.set(c.name,row.id);
  }
  for (const {account: {account_id, ...account}, snapshot:s} of preview.changes) {
    const {id:accountId} = account_id === undefined
      ? await db.assetAccount.create({data:{userId,...account}})
      : await db.assetAccount.update({where:{id:account_id,userId},data:account});
    if (!s) continue;
    const data = {positionsComplete:s.positions_complete ?? false,tradesFrom:s.trades?.from ?? null,
      tradesTo:s.trades?.to ?? null,tradeCount:s.trades?.count ?? null,total:s.total, liability:s.liability, holdingProfit:s.holding_profit,
      totalProfit:s.total_profit, asOf:s.as_of, note:s.note};
    const date = preview.date;
    const {id:snapshotId} = await db.assetSnapshot.upsert({where:{accountId_date:{accountId,date}},
      create:{accountId,date,...data}, update:data});
    const details = [
      ...s.allocations.map(a => ({...a,key:'c:' + a.category,product:null})),
      ...(s.positions ?? []).map(p => ({...p,key:itemKey(p),product:p})),
    ];
    const retained = details.map(a => a.key);
    await db.assetAllocation.deleteMany({where:{snapshotId,...(retained.length ? {itemKey:{notIn:retained}} : {})}});
    for (const a of details) {
      const itemKey = a.key, p = a.product;
      const values = {categoryId:ids.get(a.category)!,amount:a.amount, holdingProfit:a.holding_profit,
        totalProfit:a.total_profit,...(p ? {productName:p.product_name,productCode:p.product_code,
          quantity:p.quantity,closedOn:p.closed_on,realizedProfit:p.realized_profit,eventKey:p.event_key} : {})};
      await db.assetAllocation.upsert({where:{snapshotId_itemKey:{snapshotId,itemKey}},
        create:{snapshotId,itemKey,...values}, update:values});
    }
  }
}

function endpoint(run: (req: Request, db: Db, user: number) => Promise<unknown>) {
  return async (req: Request,res: Response,next: NextFunction) => {
    try {
      check(Number.isSafeInteger(req.userId) && req.userId! > 0, '登录用户无效');
      const data = await prisma.$transaction(db => run(req,db,req.userId!));
      res.json({code:0,data});
    } catch (e) {
      if (e instanceof Invalid) res.status(400).json({code:400,message:e.message});
      else next(e);
    }
  };
}
assetRouter.get('/config', endpoint((_req,db,user) => config(db,user)));
assetRouter.post('/preview', endpoint(async (req,db,user) => {
  const {preview,review,checks} = await prepare(db,user,req.body);
  return {...preview,review,checks};
}));
assetRouter.post('/confirm', endpoint(async (req,db,user) => {
  const {input,review,confirmed} = req.body ?? {};
  check(confirmed === true && typeof review === 'string','需先核对并明确确认');
  const plan = await prepare(db,user,input);
  check(plan.review === review,'数据或草稿已变化，请重新预览并确认');
  await save(db,user,plan);
  return {date:plan.preview.date, changed:plan.preview.changes.length,
    categories_changed:plan.preview.category_changes.length,summary:plan.preview.summary};
}));
// Only totals are needed for dates before the requested range.
async function comparisons(db: Db, userId: number, accounts: Account[], until: string) {
  const rows = await db.assetSnapshot.findMany({
    where: {account:{userId}, date:{lt:until}},
    select: {date:true, accountId:true, total:true}, orderBy:{date:'desc'},
  });
  const prior = new Map<string, Map<number, Amount>>();
  for (const row of rows) {
    if (!prior.has(row.date)) prior.set(row.date, new Map());
    prior.get(row.date)!.set(row.accountId, row.total?.toFixed(2) ?? null);
  }
  return (date: string, currency: string, total: Amount) => {
    if (total == null) return null;
    const scope = accounts.filter(a => a.currency === currency);
    const current = scope.filter(a => active(a, date));
    for (const [previous, values] of prior) {
      if (previous >= date || scope.some(a => active(a, previous) !== active(a, date))) continue;
      const amounts = current.map(a => values.get(a.account_id!));
      if (!amounts.every((v): v is string => v != null)) continue;
      const previousTotal = sum(amounts);
      return {date:previous, days:(Date.parse(date)-Date.parse(previous))/86400000,
        total:previousTotal, change:difference(total, previousTotal)};
    }
    return null;
  };
}

assetRouter.get('/history', endpoint(async (req,db,user) => {
  const from = req.query.from === undefined ? undefined : day(req.query.from);
  const to = req.query.to === undefined ? undefined : day(req.query.to);
  check(!from || !to || from <= to, '起止日期错误');
  const {accounts,categories} = await config(db,user);
  const details = req.query.details === '1';
  const dates = await history(db,user,details ? undefined : from,to);
  const compare = req.query.compare === '1' && dates.size
    ? await comparisons(db,user,accounts,[...dates.keys()].at(-1)!) : null;
  return [...dates].filter(([date]) => !from || date >= from).map(([date,rows]) => {
    const groups = summary(date,accounts,categories,rows);
    return {date, summary: compare ? groups.map(g => ({...g, comparison:compare(date,g.currency,g.total)})) : groups,
      ...(details ? {accounts:rows,checks:reviewChecks(dates,date,rows)} : {})};
  });
}));
