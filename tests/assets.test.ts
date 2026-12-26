import request from 'supertest';
import {app, authHeader, createAuthenticatedUser} from './helpers.js';
import prisma from '../src/prisma.js';

const root = '/api/assets/';
const date = '2026-12-06';
const next = '2026-12-13';
const bank = {name:'银行',type:'银行',total:'2000.01',allocations:[{category:'货币',amount:'2000.01'}]};
const stock = {name:'证券',type:'证券',total:10000,holding_profit:1000,total_profit:1200,
  allocations:[{category:'债基理财',amount:4000,holding_profit:1200},
    {category:'激进产品',amount:6000,holding_profit:-200}]};
const first = {date,accounts:[bank,stock]};
let token: string;
beforeEach(async () => { token = (await createAuthenticatedUser()).token; });
function post(action:string, body:any, auth=token) {
  return request(app).post(root+action).set(authHeader(auth)).send(body);
}
async function record(input:any) {
  const {body} = await post('preview',input).expect(200);
  const {body:result} = await post('confirm',{input,review:body.data.review,confirmed:true}).expect(200);
  return result.data;
}
async function read() {
  return (await request(app).get(root+'history?details=1').set(authHeader(token)).expect(200)).body.data;
}
it('does not write previews, rejects missing confirmation, changed data and cross-owner writes',async()=>{
  await request(app).get(root+'history').expect(401);
  const other = (await createAuthenticatedUser()).token;
  const review = (await post('preview',first).expect(200)).body.data.review;
  const payload = {input:first,review,confirmed:true};
  expect(await read()).toEqual([]);
  await post('confirm',{...payload,confirmed:false}).expect(400);
  await post('confirm',{...payload,input:{...first,date:next}}).expect(400);
  await post('confirm',payload,other).expect(400);
  await post('confirm',payload).expect(200);
  await post('confirm',payload).expect(400);
  expect((await record(first)).changed).toBe(0);
  expect((await read())[0].accounts).toHaveLength(2);
  expect((await request(app).get(root+'history').set(authHeader(other))).body.data).toEqual([]);
});
it('keeps transfers, profits, missing accounts, and allocation supplements separate',async()=>{
  const a = (await record(first)).summary[0];
  expect(a).toMatchObject({total:'12000.01',unclassified:'0.00',holding_profit:{known_sum:'1000.00',known:1},total_profit:{known_sum:'1200.00'}});
  const b = (await record({date:next,accounts:[{name:'证券',total:11000,holding_profit:1000}]})).summary[0];
  expect(b).toMatchObject({missing:['银行'],total:null,known_assets:'11000.00',unclassified:'11000.00'});
  const supplement = {name:'证券',allocations:[{category:'红利产品',amount:11000,holding_profit:1000}]};
  const c = (await record({date:next,accounts:[{name:'银行',total:'1000.01'},supplement]})).summary[0];
  expect(c).toMatchObject({complete:true,total:a.total,holding_profit:{known_sum:'1000.00'},unclassified:'1000.01'});
  expect((await read())[1].accounts).toHaveLength(2);
  const update = {date:next,accounts:[{name:'证券',remove_categories:['红利产品'],allocations:[{category:'债基理财',amount:11000}]}]};
  expect((await record(update)).summary[0].groups[0].category).toBe('债基理财');
});
it('rejects duplicate and invalid items as a batch',async()=>{
  for (const input of [{date,accounts:[bank,bank]},{date:'2026-02-30',accounts:[bank]},
    {date,accounts:[bank,{...stock,total:1}]},{date,accounts:[{...bank,total:'1.234'}]},
    {date,accounts:[{...bank,allocations:[{category:'未知',amount:1}]}]},
    {date,accounts:[{...bank,allocations:[...bank.allocations,...bank.allocations]}]}]) {
    await post('preview',input).expect(400);
  }
  expect(await read()).toEqual([]);
});
it('preserves prior days, handles currencies, debts, Beijing time and new categories',async()=>{
  const input = {date,categories:[{name:'黄金',color:'#ccbb11'}],accounts:[
    {name:'卡',type:'信用卡',total:0,liability:'20.20',as_of:'2026-12-06 00:30'},
    {name:'金',type:'基金',total:30,allocations:[{category:'黄金',amount:30}]},
    {name:'美元',type:'银行',currency:'USD',total:10}]};
  const r = await record(input);
  expect(r.summary).toHaveLength(2);
  expect(r.summary[0].net_after_known_debt).toBe('9.80');
  expect((await read())[0].accounts[0].as_of).toBe('2026-12-05T16:30:00.000Z');
  await record({date:next,accounts:[{name:'卡',end:next}]});
  expect((await read())[0].summary[0].accounts).toContain('卡');
});
it('rolls back the entire batch on write failure',async()=>{
  const review = (await post('preview',first)).body.data.review;
  await prisma.$executeRawUnsafe("CREATE TRIGGER stop_assets BEFORE INSERT ON asset_accounts WHEN NEW.name='证券' BEGIN SELECT RAISE(ABORT,'test'); END");
  try {
    await post('confirm',{input:first,review,confirmed:true}).expect(500);
    expect(await read()).toEqual([]);
    expect((await request(app).get(root+'config').set(authHeader(token))).body.data.accounts).toEqual([]);
  } finally { await prisma.$executeRawUnsafe('DROP TRIGGER stop_assets'); }
});

it('resolves owned account IDs and rejects mismatches, duplicates and foreign IDs', async () => {
  await record(first);
  const account_id = (await request(app).get(root+'config').set(authHeader(token))).body.data.accounts[0].account_id;
  expect(account_id).toBeGreaterThan(0);
  const item = {account_id,total:1500};
  const other = (await createAuthenticatedUser()).token;
  await post('preview',{date,accounts:[item]},other).expect(400);
  await post('preview',{date,accounts:[{...item,name:'招行'}]}).expect(400);
  await post('preview',{date,accounts:[item,bank]}).expect(400);
  await post('preview',{date,accounts:[{account_id:0,name:'银行',total:1500}]}).expect(400);
  await record({date:next,accounts:[item]});
  expect((await read())[1].accounts[0]).toMatchObject({account_id,name:'银行',total:'1500.00',allocations:[]});
});

it('patches categories and individual profit fields without dropping omitted items',async()=>{
  await record(first);
  const patch = (data:object) => ({date,accounts:[{name:'证券',...data}]});
  expect((await record(patch({allocations:[]}))).changed).toBe(0);
  await record(patch({allocations:[{category:'债基理财',amount:3500},{category:'货币',amount:500}]}));
  await record(patch({allocations:[{category:'激进产品',total_profit:35}]}));
  const items = (await read())[0].accounts[1].allocations;
  expect(items).toHaveLength(3);
  expect(items).toContainEqual(expect.objectContaining({category:'债基理财',amount:'3500.00',holding_profit:'1200.00'}));
  expect(items).toContainEqual(expect.objectContaining({category:'激进产品',amount:'6000.00',holding_profit:'-200.00',total_profit:'35.00'}));
  for (const bad of [{remove_categories:['不存在']},{remove_categories:['货币','货币']},
    {remove_categories:['货币'],allocations:[{category:'货币',amount:0}]},
    {allocations:[{category:'债基理财',amount:3501}]}]) await post('preview',patch(bad)).expect(400);
  const remove = patch({remove_categories:['货币']});
  const plan = (await post('preview',remove).expect(200)).body.data;
  expect(plan.previous[0].allocations).toHaveLength(3);
  expect(plan.changes[0].snapshot.allocations).toHaveLength(2);
  expect((await read())[0].accounts[1].allocations).toHaveLength(3);
  await record(remove);
  expect((await read())[0].accounts[1].allocations).toHaveLength(2);
});

it('compares exact account sets for each currency, skipping incomplete dates and range boundaries',async()=>{
  const earlier = '2026-12-05';
  const usd = {name:'美元',type:'银行',currency:'USD',total:300};
  await record({date:'2026-11-30',accounts:[bank,stock]});
  await record({date:earlier,accounts:[bank,stock,usd]});
  await record({date,accounts:[bank,{...usd,total:250}]});
  await record({date:next,accounts:[bank,{...stock,total:11000},usd]});
  const compare = async (d:string) => (await request(app).get(root+'history?compare=1&from='+d+'&to='+d)
    .set(authHeader(token)).expect(200)).body.data[0].summary;
  expect((await compare('2026-11-30'))[0].comparison).toBeNull();
  expect((await compare(date))[0].comparison).toBeNull();
  const [cny,dollars] = await compare(next);
  expect(cny.comparison).toEqual({date:earlier,days:8,total:'12000.01',change:'1000.00'});
  expect(dollars.comparison).toMatchObject({date,days:7,change:'50.00'});
  await record({date:next,accounts:[{name:'新增',type:'银行',total:20}]});
  expect((await compare(next))[0].comparison).toBeNull();
});

const security = {name:'券商',type:'证券',total:10000,positions_complete:true};
const etf = {product_name:'测试甲',product_code:'SH.000001',category:'激进产品',amount:3000,quantity:100,holding_profit:200};
const gold = {product_name:'测试乙',product_code:'SH.000002',category:'激进产品',amount:1000,quantity:20};
const cycle = (day:string, extra:object) => ({date:day,accounts:[{...security,...extra}]});
async function inspect(day:string, extra:object) {
  const result = await post('preview',cycle(day,extra)).expect(200);
  return result.body.data.checks[0].activity;
}
it('detects changed quantity when market value stays flat and ignores price-only changes',async()=>{
  await record(cycle(date,{positions:[etf,gold]}));
  const positions = [{...etf,quantity:200,category:undefined},{...gold,quantity:10}];
  const x = await inspect(next,{positions});
  expect(x.findings.map((p:any)=>p.delta)).toEqual(['100','-10']);
  expect(x.result).toContain('待核实');
  const same = await inspect(next,{positions:[{...etf,amount:3200,holding_profit:400},gold]});
  expect(same.findings).toEqual([]);
  expect(same.result).toContain('不能排除');
  const different = await inspect(next,{positions:[{...etf,holding_profit:150},gold]});
  expect(different.findings[0].reason).toContain('仅供核对');
  await record(cycle(next,{positions}));
  const day2 = (await read())[1];
  expect(day2.accounts[0].positions[0].category).toBe('激进产品');
  expect(day2.checks[0].activity).toEqual(x);
  expect((await record(cycle(next,{positions}))).changed).toBe(0);
});
it('keeps an incomplete list distinct from an empty portfolio and handles reopening',async()=>{
  await record(cycle(date,{positions:[etf]}));
  const unknown = await inspect(next,{positions_complete:false});
  expect(unknown.findings).toEqual([]);
  expect(unknown.result).toContain('不足');
  const changed = await inspect(next,{positions:[gold]});
  expect(changed.findings).toHaveLength(2);
  expect(changed.result).not.toContain('已确认');
  const exit = {product_name:etf.product_name,product_code:etf.product_code,closed_on:'2026-12-10',realized_profit:-10};
  await record(cycle(next,{positions:[exit,etf]}));
  const second = (await read())[1];
  expect(second.checks[0].activity.result).toContain('已确认清仓');
  expect(second.summary[0].groups[0].amount).toBe('3000.00');
  await post('preview',cycle('2026-12-20',{positions:[exit]})).expect(400);
});
it('verifies same-position round trips only with dated trade evidence',async()=>{
  const positions = [etf];
  await record(cycle(date,{positions}));
  const trades = {from:'2026-12-07',to:next,count:2};
  const yes = await inspect(next,{positions,trades});
  expect(yes.result).toBe('期间有成交');
  expect(yes.findings).toEqual([]);
  expect((await inspect(next,{positions,trades:{...trades,count:0}})).result).toContain('汇总为零');
  expect((await inspect(next,{positions,trades:{...trades,from:'2026-12-01'}})).covers_period).toBe(false);
  await record(cycle(next,{positions,trades}));
  expect((await read())[1].checks[0].activity).toEqual(yes);
  await post('preview',cycle(next,{trades:{...trades,count:-1}})).expect(400);
});
it('counts each category once and preserves product rows on partial updates',async()=>{
  const allocations = [{category:etf.category,amount:5000}];
  const input = cycle(date,{allocations,positions:[etf,gold]});
  const a = await record(input);
  expect(a.summary[0].groups[0].amount).toBe('5000.00');
  expect((await read())[0].checks[0].unallocated_in_category[0].remaining).toBe('1000.00');
  await post('preview',cycle(date,{positions:[{...etf,amount:4001}]})).expect(400);
  await post('preview',cycle(date,{positions:[gold,gold]})).expect(400);
  await record(cycle(date,{positions:[{...etf,amount:4000}]}));
  expect((await read())[0].accounts[0].positions).toHaveLength(2);
  await record(cycle(date,{positions:[{product_name:etf.product_name,product_code:etf.product_code,remove:true}]}));
  expect((await read())[0].accounts[0].positions).toHaveLength(1);
});
