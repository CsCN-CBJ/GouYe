# 生活提醒

使用机器人自己的账号和本机接口。脚本复用 api_client.py，命令从包含 skill 的目录运行。规则保存在 GouYe。手机在北京时间约 23:00 本地通知，离线时按缓存执行。无需创建 QQ 定时任务、重复待办或另发提醒。此文档不改变日报流程。

## 先查后改

```bash
python3 skill/scripts/reminders.py list
python3 skill/scripts/reminders.py pending
```

只处理当前账号。先按标题找到已有规则，不重复创建。未提供的日期、数量不能猜。操作后再查 list 核对。edit 和 restock 必须使用刚查到的原始 updated_at，冲突或超时先回查，不能直接重加库存。下列示例的编号、时间、数量须换成实际值。

- 浇花。间隔 3 个北京时间自然日，提前 1 天，23:00 左右提醒。先查 api_client.get_checkin_templates()，复用同名无必填字段的模板，缺少时按既有模板确认流程创建。实际完成已有打卡可省略 start_date，否则填上次完成日。不要为起算日期捏造打卡。
- 买滤纸。本人核实当天剩余总量后启用，每天消耗 1 张，剩 3 张开始提醒。已下单只改 ordered 为 true，暂停催购。到货再按实际新增量 restock，自动扣除此前消耗、加上新增量并解除暂停。校准用 edit 直接填总量和核对日，勿将总量当新增量。记账、下单、到货分开，同一订单只加一次，不确定就问。
- 未确定周期的任务暂不启用。仅在明确要求后配置。停用任一规则用 edit 将 enabled 设为 false。

```bash
R=skill/scripts/reminders.py
echo '{"updated_at":"原版本时间","template_id":12,"start_date":"2026-12-25","enabled":true}' | python3 "$R" edit 1
echo '{"updated_at":"原版本时间","quantity":10,"start_date":"2026-12-27","ordered":false,"enabled":true}' | python3 "$R" edit 2
echo '{"updated_at":"原版本时间","ordered":true}' | python3 "$R" edit 2
python3 "$R" restock 2 20 '原版本时间' --date 2026-12-30
echo '{"title":"换床单","type":"cycle","interval_days":14,"advance_days":1}' | python3 "$R" create
```

## 手机完成反馈

pending 只读。只有周期打卡有「已完成」。手机点击后立即按实际时间重算，不唤醒机器人。机器人在明确获准处理时按时间从早到晚逐条执行。不要再单独调用 create_checkin。只读判断、预览阶段禁止 process。

```bash
python3 skill/scripts/reminders.py process 反馈UUID
python3 skill/scripts/reminders.py process 反馈UUID --link 已核实的打卡ID
```

第一条在同一事务内按 occurred_at 原时间写正式打卡并确认反馈，重试返回相同 checkin_id。若当日已有同类打卡，会保留反馈待核实。确认同一件事才使用第二条关联，不能按日期自行合并多次打卡。随后回查 pending 和正式打卡。库存不接受手机完成反馈。「明天提醒」仅手机生效。

## 接口

认证沿用 GouYe 普通登录。手机 HTTPS 仅开放前两项，管理接口仅服务器本机调用。日期 YYYY-MM-DD 为北京时间，带 Z 的时刻为 UTC，展示时转东八区。

| 方法与路径 | 输入和结果 |
|---|---|
| GET /api/reminders | 本人规则数组，含 last_checkin、pending、updated_at |
| POST /api/reminders/feedback | id 为手机生成的 UUID，reminder_id、action=completed、occurred_at 为实际点击时刻。重试复用原编号与时间 |
| POST /api/reminders | title、type 必填，默认 enabled=false，remind_time 为 HH:mm，默认 23:00 |
| PUT /api/reminders/:id | updated_at 加变更字段，禁止改变类型或改绑已关联模板 |
| PUT /api/reminders/feedback/:id | action 为 record 或 link，link 还需 checkin_id |

cycle 需 interval_days，启用需 template_id 和最近打卡或 start_date。提前天数 advance_days 小于周期。stock 启用需 quantity、start_date，daily_consumption 默认为 1，threshold 默认为 3，ordered 默认为 false。date 需 due_date，可设 advance_days，到期后由机器人停用。只发送对应类型的字段。参数错误检查字段，未登录先重新认证，冲突先核对原记录。切勿把凭证或个人业务数据写入使用文档。
