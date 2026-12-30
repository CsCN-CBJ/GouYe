#!/usr/bin/env python3
"""GouYe 生活提醒。只在明确调用时执行，无轮询、无自动打卡。"""
import argparse
from datetime import date, datetime, timedelta, timezone
import json
import sys
import uuid

import api_client as api

BASE = '/api/reminders'
BJ = timezone(timedelta(hours=8))


def call(method, path='', data=None):
    result = api._request(method, BASE + path, data=data)
    if result.get('message') == 'Token verification failed' and api._login().get('code') == 0:
        result = api._request(method, BASE + path, data=data)
    if result.get('code') != 0 or 'data' not in result:
        raise ValueError(result.get('message', '请求失败'))
    return result['data']


def remaining(row, when):
    if row['quantity'] is None or not row['start_date']:
        raise ValueError('先核实当前总量，用校准方式设置库存')
    days = (when - date.fromisoformat(row['start_date'])).days
    if days < 0:
        raise ValueError('日期早于最近一次核对，请先核实时间')
    return max(0, row['quantity'] - days * row['daily_consumption'])


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    sub.add_parser('list')
    sub.add_parser('pending')
    sub.add_parser('create', help='从标准输入读取 JSON，默认停用')
    edit = sub.add_parser('edit', help='从标准输入读取修改字段，需带 updated_at')
    edit.add_argument('id', type=int)
    stock = sub.add_parser('restock', help='到货后追加，需提供核对过的原版本时间')
    stock.add_argument('id', type=int)
    stock.add_argument('count', type=int)
    stock.add_argument('updated_at')
    stock.add_argument('--date', type=date.fromisoformat, default=datetime.now(BJ).date())
    process = sub.add_parser('process', help='逐条处理明确的完成反馈')
    process.add_argument('id', type=uuid.UUID)
    process.add_argument('--link', type=int, help='关联核实过的同日同类打卡')
    args = parser.parse_args()
    if args.command == 'list':
        return call('GET')
    if args.command == 'pending':
        return [dict(f, title=r['title'], template_id=r['template_id'], reminder_id=r['id'])
                for r in call('GET') for f in r['pending']]
    if args.command == 'process':
        payload = {'action':'record'} if args.link is None else {'action':'link','checkin_id':args.link}
        return call('PUT', '/feedback/' + str(args.id), payload)
    if args.command == 'restock':
        row = next((r for r in call('GET') if r['id']==args.id and r['type']=='stock'), None)
        if not row or row['updated_at'] != args.updated_at:
            raise ValueError('库存规则不存在或版本已变化，先回查')
        if args.count <= 0 or args.date > datetime.now(BJ).date():
            raise ValueError('需要正数和实际到货日期')
        payload = {'quantity':remaining(row,args.date)+args.count,'ordered':False,
                   'start_date':args.date.isoformat(),'updated_at':args.updated_at}
        return call('PUT','/'+str(args.id),payload)
    payload = json.load(sys.stdin)
    if args.command == 'create':
        return call('POST','',payload)
    return call('PUT','/'+str(args.id),payload)


if __name__ == '__main__':
    try:
        print(json.dumps(run(), ensure_ascii=False))
    except (ValueError, KeyError, TypeError) as exc:
        sys.exit(str(exc))
