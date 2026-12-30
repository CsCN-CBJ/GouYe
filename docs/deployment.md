# 部署指南

## 环境要求

- Node.js 18+
- npm

## 部署步骤

### 1. 克隆代码

```bash
git clone <repository-url>
cd <project-directory>
```

### 2. 配置环境变量

```bash
cp .env.example .env
# 编辑 .env 文件，填写 DATABASE_URL、JWT_SECRET_KEY、PORT
```

### 3. 安装依赖并启动

```bash
npm ci
npx prisma generate
npm start
```

或直接使用启动脚本（含 pm2 管理）：

```bash
bash scripts/run.sh
```

`run.sh` 自动完成：安装 pm2（如未安装）→ `npm ci` → `prisma generate` → `pm2 start` → 健康检查。

应用将在 `http://0.0.0.0:<PORT>` 运行（默认 7001）。

## 生产环境部署

### 线上重启与检查

使用运行服务的账号登录服务器，进入项目目录。后端由进程管理工具 PM2 管理。日常重启只需执行 `pm2 restart gouye`。检查前将当前终端的 `PORT` 设为实际服务端口。

```bash
pm2 restart gouye
pm2 status gouye
curl -fsS "http://127.0.0.1:${PORT:-7001}/" -o /dev/null
pm2 logs gouye --lines 30 --nostream
```

等待进程显示 online，确认首页请求成功，再验证本次修改涉及的接口。线上未开启文件监听、定时拉取代码或凌晨重启。更新源码或 .env 后需手动重启。涉及依赖或数据库结构时，先按该版本说明处理。重启不会从 GitHub 下载代码。

## 生产环境建议

- 使用 Nginx 反向代理 + HTTPS
- 定期备份 SQLite 数据库文件（默认 `prisma/gouye.db`）
- 设置足够强度的 `JWT_SECRET_KEY`（推荐 `openssl rand -hex 32` 生成）
- 监控 PM2 进程状态和内存使用

## 常见问题排查

### 数据库连接失败

检查 `.env` 中的 `DATABASE_URL` 格式是否为 `file:./xxx.db`，`prisma/` 目录下数据库文件是否存在且可写。

### Prisma Client 未生成

```bash
npx prisma generate
```

### 端口被占用

修改 `.env` 中的 `PORT` 值，或在启动时指定：

```bash
PORT=9000 npm start
```

### 生活提醒

先备份数据库，再执行一次 `prisma/migrations/20261227000000_reminders/migration.sql`，生成 Prisma 客户端并重启 GouYe。手机的 HTTPS 入口只代理 GET /api/reminders 和 POST /api/reminders/feedback。代理应设置 X-Forwarded-Proto，管理操作只接受本机直连。机器人目录保留自己的 api_client.py，只安装 skill/scripts/reminders.py、skill/references/reminders.md 以及 SKILL.md 的生活提醒索引。使用登录账号验证 list 和 pending，禁止把测试反馈写到正式库。
