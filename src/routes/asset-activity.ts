import {Prisma} from '@prisma/client';

export type Position = {
  product_name: string; product_code: string | null; category: string; amount: string;
  quantity: string | null; holding_profit: string | null; total_profit: string | null;
  closed_on: string | null; realized_profit: string | null; event_key: string | null;
};
export type Evidence = {
  positions?: Position[];
  positions_complete?: boolean;
  trades?: {from: string; to: string; count: number};
};
export function identity(p: Pick<Position,'product_code'|'product_name'>) {
  return p.product_code ? 'code:' + p.product_code : 'name:' + p.product_name;
}
export function itemKey(p: Pick<Position,'product_code'|'product_name'|'closed_on'|'event_key'>) {
  return JSON.stringify([identity(p), p.closed_on, p.event_key]);
}

export function activity(date: string, current: Evidence, earlier: Map<string, Evidence>) {
  const history = [...earlier].filter(([d]) => d < date).reverse();
  const previous = history.find(([,s]) => s.positions_complete || s.positions?.some(p => !p.closed_on));
  const findings: {product:string; code:string|null; reason:string; delta?:string}[] = [];
  const positions = current.positions ?? [];
  const held = positions.filter(p => !p.closed_on);
  const closed = positions.filter(p => p.closed_on);
  const prior = previous?.[1].positions?.filter(p => !p.closed_on) ?? [];
  function flag(p: Position, reason: string, delta?:string) {
    findings.push({product:p.product_name, code:p.product_code, reason, delta});
  }
  for (const p of held) {
    const old = prior.find(q => identity(q) === identity(p));
    if (!old) {
      if (previous?.[1].positions_complete) flag(p,'新出现，待核对');
      continue;
    }
    if (p.quantity !== null && old.quantity !== null) {
      const delta = new Prisma.Decimal(p.quantity).minus(old.quantity);
      if (!delta.isZero()) {
        flag(p,delta.isPositive() ? '持有数量增加' : '持有数量减少',delta.toString());
        continue;
      }
    }
    if (p.holding_profit !== null && old.holding_profit !== null) {
      // A change in implied cost can also be caused by distributions or a broker adjustment.
      const diff = new Prisma.Decimal(p.amount).minus(p.holding_profit).minus(old.amount).plus(old.holding_profit);
      if (!diff.isZero()) flag(p,'市值减持仓盈亏的差额发生变化，仅供核对',diff.toFixed(2));
    }
  }
  if (current.positions_complete) {
    const knownExits = [...closed,...history.flatMap(([,s]) => s.positions ?? [])];
    for (const p of prior) {
      if (held.some(q => identity(q) === identity(p))) continue;
      if (knownExits.some(q => identity(q) === identity(p) && q.closed_on && q.closed_on > previous![0])) continue;
      flag(p,'本期未见，先核对列表范围，不能推断清仓');
    }
  }
  const from = history[0]?.[0];
  const holdingsFrom = previous?.[0];
  const exits = closed.filter(p => from && p.closed_on! > from && p.closed_on! <= date);
  const trades = current.trades;
  const start = from ? new Date(Date.parse(from)+86400000).toISOString().slice(0,10) : null;
  const covers = trades && trades.from === start && trades.to === date;
  let result = !from ? '首次记录，缺少比较基准'
    : findings.length ? '发现持仓变化，买卖待核实'
    : current.positions_complete && previous?.[1].positions_complete
      ? '未发现可见变化，不能排除期间买卖' : '明细不足，暂无法核实';
  if (exits.length) result = '期间有已确认清仓';
  if (trades && !covers) {
    const detail = trades.count ? '有成交' : '汇总为零';
    result += '；另有成交证据：' + trades.from + ' 至 ' + trades.to + ' ' + detail;
  }
  if (covers && trades) {
    result = trades.count > 0 ? '期间有成交' : exits.length || (holdingsFrom === from && findings.length)
      ? '成交为零但持仓有变化，请核对区间或非交易变动' : '该区间成交汇总为零';
  }
  return {from:start, to:date, holdings_from:holdingsFrom ?? null, result, findings, closed:exits,
    trades:trades ?? null, covers_period:!!covers};
}
