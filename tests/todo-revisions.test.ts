import request from 'supertest';
import prisma from '../src/prisma.js';
import { app, createAuthenticatedUser, authHeader } from './helpers.js';
import { truncateAll } from './setup.js';

describe('TODO atomic revisions', () => {
  let token: string;

  beforeAll(async () => {
    await truncateAll();
    ({ token } = await createAuthenticatedUser());
  });

  afterEach(async () => {
    await prisma.$executeRawUnsafe('DROP TRIGGER IF EXISTS test_todo_version_rollback');
  });

  async function createTask(overrides = {}) {
    const response = await request(app).post('/api/todos').set(authHeader(token))
      .send({ title: 'Revision test', domain: 'work', status: 'not_started', comment: 'Original', ...overrides });
    expect(response.status).toBe(201);
    return response.body.data;
  }

  async function forceVersionFailure() {
    await prisma.$executeRawUnsafe(`CREATE TRIGGER test_todo_version_rollback
      BEFORE INSERT ON todo_versions WHEN NEW.comment = 'force-rollback'
      BEGIN SELECT RAISE(ABORT, 'forced version failure'); END`);
  }

  it('creates each initial status with exactly one snapshot', async () => {
    for (const status of ['not_started', 'in_progress', 'blocked', 'completed', 'cancelled']) {
      const task = await createTask({ status });
      expect(task.status).toBe(status);
      expect(task.current_version).toBe(1);
      expect(Boolean(task.completed_at)).toBe(status === 'completed');
      expect(await prisma.todoVersion.count({ where: { todoId: task.id } })).toBe(1);
    }
  });

  it('rejects invalid initial status and oversized or non-string comments', async () => {
    for (const invalid of [{ status: 'unknown' }, { comment: 'a'.repeat(501) }, { comment: 42 }]) {
      const response = await request(app).post('/api/todos').set(authHeader(token))
        .send({ title: 'Invalid', domain: 'work', ...invalid });
      expect(response.status).toBe(400);
    }
  });

  it('combines status and comment into one version and exposes their changes', async () => {
    const task = await createTask();
    const response = await request(app).put(`/api/todos/${task.id}`).set(authHeader(token))
      .send({ status: 'completed', comment: 'Finished' });
    expect(response.status).toBe(200);
    expect(response.body.data.current_version).toBe(2);
    expect(await prisma.todoVersion.count({ where: { todoId: task.id } })).toBe(2);
    const history = await request(app).get(`/api/todos/${task.id}/versions?limit=1`).set(authHeader(token));
    expect(history.body.data[0].changes.status).toEqual({ before: 'not_started', after: 'completed' });
    expect(history.body.data[0].changes.comment).toEqual({ before: 'Original', after: 'Finished' });
    expect(history.body.data[0].change_summary).toBe('状态更新、备注更新');
    expect(history.body.data[0].comment).toBe('Finished');
  });

  it('preserves omitted comments, clears explicit empty comments and rejects null', async () => {
    const task = await createTask();
    const changed = await request(app).put(`/api/todos/${task.id}`).set(authHeader(token)).send({ status: 'blocked' });
    expect(changed.status).toBe(200);
    expect(changed.body.data.comment).toBe('Original');
    const cleared = await request(app).put(`/api/todos/${task.id}`).set(authHeader(token)).send({ comment: '' });
    expect(cleared.body.data.comment).toBe('');
    expect(cleared.body.data.current_version).toBe(3);
    const invalid = await request(app).put(`/api/todos/${task.id}`).set(authHeader(token)).send({ comment: null });
    expect(invalid.status).toBe(400);
  });

  it('does not change updated_at or add a version for an unchanged request', async () => {
    const task = await createTask();
    const response = await request(app).put(`/api/todos/${task.id}`).set(authHeader(token))
      .send({ status: task.status, comment: task.comment });
    expect(response.body.data.current_version).toBe(1);
    expect(response.body.data.updated_at).toBe(task.updated_at);
    const empty = await request(app).put(`/api/todos/${task.id}`).set(authHeader(token)).send({});
    expect(empty.body.data.current_version).toBe(1);
  });

  it('computes changes correctly for ascending, limited and single-version requests', async () => {
    const task = await createTask();
    await request(app).put(`/api/todos/${task.id}`).set(authHeader(token)).send({ comment: 'Second' });
    await request(app).put(`/api/todos/${task.id}`).set(authHeader(token)).send({ status: 'blocked' });
    const ascending = await request(app).get(`/api/todos/${task.id}/versions?order=asc&limit=2`).set(authHeader(token));
    expect(ascending.body.data[0].change_summary).toBe('创建需求');
    expect(ascending.body.data[1].changes.comment.after).toBe('Second');
    const limited = await request(app).get(`/api/todos/${task.id}/versions?limit=1`).set(authHeader(token));
    expect(limited.body.data[0].version_number).toBe(3);
    expect(limited.body.data[0].changes.status.after).toBe('blocked');
    const single = await request(app).get(`/api/todos/${task.id}/versions/3`).set(authHeader(token));
    expect(single.body.data.changes).toEqual(limited.body.data[0].changes);
  });

  it('rolls back creation when its snapshot cannot be saved', async () => {
    const before = await prisma.todo.count();
    await forceVersionFailure();
    const response = await request(app).post('/api/todos').set(authHeader(token))
      .send({ title: 'Rollback creation', domain: 'work', comment: 'force-rollback' });
    expect(response.status).toBe(500);
    expect(await prisma.todo.count()).toBe(before);
  });

  it('rolls back status, completed_at and comment when snapshot creation fails', async () => {
    const task = await createTask();
    await forceVersionFailure();
    const response = await request(app).put(`/api/todos/${task.id}`).set(authHeader(token))
      .send({ status: 'completed', comment: 'force-rollback' });
    expect(response.status).toBe(500);
    const after = await request(app).get(`/api/todos/${task.id}`).set(authHeader(token));
    expect(after.body.data.status).toBe('not_started');
    expect(after.body.data.completed_at).toBeNull();
    expect(after.body.data.comment).toBe('Original');
    expect(after.body.data.updated_at).toBe(task.updated_at);
    expect(after.body.data.current_version).toBe(1);
  });
});
