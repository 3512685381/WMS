#!/usr/bin/env python3
"""P0 真实模型与跨服务验收；使用 fastapi/.venv/bin/python 运行，见 --help。"""
from __future__ import annotations

import argparse
import asyncio
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import importlib.metadata
import json
import os
from pathlib import Path
import platform
import re
import statistics
import signal
import socket
import subprocess
import sys
import time
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'fastapi'))
import httpx
import pymysql
from pymysql.constants import CLIENT
from app.core.config import settings

PASSWORD = 'WmsDemo@2026'  # 仅用于新建的隔离验收库的种子账号。
PORTS = {'java': 18080, 'ai': 18000, 'web': 15173}


def save(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2, default=str) + '\n')


def connection(database=None, multi=False):
    url = settings.mysql_url()
    return pymysql.connect(host=url.host or '127.0.0.1', port=url.port or 3306,
                           user=url.username, password=url.password, database=database,
                           charset='utf8mb4', autocommit=True,
                           cursorclass=pymysql.cursors.DictCursor,
                           client_flag=CLIENT.MULTI_STATEMENTS if multi else 0)


class Run:
    def __init__(self, directory):
        self.directory = Path(directory).resolve()
        self.state_path = self.directory / 'state.json'
        self.state = json.loads(self.state_path.read_text()) if self.state_path.exists() else {}
        if self.state and not re.fullmatch(r'wms_p0_\d{14}_test', self.state.get('database', '')):
            raise RuntimeError('仅允许访问本脚本新建的 wms_p0_*_test 隔离库')
        self.result_path = self.directory / 'results.json'
        self.results = json.loads(self.result_path.read_text()) if self.result_path.exists() else {}
        self.tokens = {}

    def url(self, service):
        return f"http://127.0.0.1:{self.state['ports'][service]}"

    def persist(self):
        save(self.state_path, self.state)
        save(self.result_path, self.results)

    def sql(self, sql, args=()):
        with connection(self.state['database']) as db, db.cursor() as cursor:
            cursor.execute(sql, args)
            return cursor.fetchall() if cursor.description else []

    def record(self, name, **details):
        self.results[name] = {'passed': True, **details}
        self.persist()
        print(json.dumps({'case': name, **self.results[name]}, ensure_ascii=False, default=str), flush=True)

    def spawn(self, service):
        env = os.environ.copy()
        url = settings.mysql_url().set(database=self.state['database'])
        env.update(WMS_DB_NAME=self.state['database'], WMS_DB_USER=url.username or '',
                   WMS_DB_PASSWORD=url.password or '', JWT_SECRET=settings.jwt_secret.get_secret_value(),
                   DATABASE_URL=url.render_as_string(hide_password=False), PYTHONUNBUFFERED='1')
        port = self.state['ports'][service]
        if service == 'java':
            env['SPRING_DATASOURCE_URL'] = (
                f'jdbc:mysql://{url.host or "127.0.0.1"}:{url.port or 3306}/{self.state["database"]}'
                '?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false')
            command = ['mvn', '-q', 'spring-boot:run', f'-Dspring-boot.run.arguments=--server.port={port}']
            cwd = ROOT / 'springboot'
        elif service == 'ai':
            command = [str(ROOT / 'fastapi/.venv/bin/python'), '-m', 'uvicorn', 'app.main:app',
                       '--host', '127.0.0.1', '--port', str(port)]
            cwd = ROOT / 'fastapi'
        else:
            env.update(WMS_WEB_PORT=str(port), WMS_API_TARGET=self.url('java'), WMS_AI_TARGET=self.url('ai'))
            command = ['npm', 'run', 'dev']
            cwd = ROOT / 'vue'
        with (self.directory / f'{service}.log').open('ab') as log:
            child = subprocess.Popen(command, cwd=cwd, env=env, stdout=log, stderr=log, start_new_session=True)
        self.state.setdefault('pids', {})[service] = child.pid
        self.persist()

    def prepare(self):
        if self.state:
            raise RuntimeError('该运行目录已存在，请指定新目录')
        self.directory.mkdir(parents=True, mode=0o700)
        for port in PORTS.values():
            with socket.socket() as sock:
                if sock.connect_ex(('127.0.0.1', port)) == 0:
                    raise RuntimeError(f'隔离端口 {port} 已被占用')
        name = 'wms_p0_' + datetime.now(timezone.utc).strftime('%Y%m%d%H%M%S') + '_test'
        with connection(multi=True) as db, db.cursor() as cursor:
            cursor.execute('SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME=%s', (name,))
            if cursor.fetchone():
                raise RuntimeError('目标库已存在，禁止覆盖')
            cursor.execute((ROOT / 'wms.sql').read_text().replace('wms_db', name))
            while cursor.nextset():
                pass
        self.state = {'database': name, 'ports': PORTS, 'created_at': datetime.now(timezone.utc).isoformat(),
                      'head': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
                      'model': settings.deepseek_model, 'gateway_host': httpx.URL(settings.deepseek_base_url).host}
        self.results['environment'] = {'platform': platform.platform(), 'cpu_count': os.cpu_count(),
                                       'python': platform.python_version(),
                                       'packages': {name: importlib.metadata.version(name)
                                                    for name in ['fastapi', 'starlette', 'sqlalchemy', 'langchain', 'openai']}}
        self.persist()
        for service in ['java', 'ai', 'web']:
            self.spawn(service)
        for service, path, code in [('java', '/api/auth/me', 401), ('ai', '/ai/health', 200), ('web', '/login', 200)]:
            self.wait(service, path, code)
        self.state['baseline'] = self.balance()
        self.persist()
        self.record('isolated_environment', database=name, ports=PORTS, model=self.state['model'])

    def wait(self, service, path, code, timeout=60):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                if httpx.get(self.url(service) + path, timeout=2).status_code == code:
                    return
            except httpx.HTTPError:
                pass
            time.sleep(.5)
        raise RuntimeError(f'{service} 未能就绪，见隔离运行目录日志')

    def token(self, role='admin'):
        if role not in self.tokens:
            response = httpx.post(self.url('java') + '/api/auth/login',
                                  json={'username': role, 'password': PASSWORD}, timeout=30)
            response.raise_for_status()
            self.tokens[role] = response.json()['data']['token']
        return self.tokens[role]

    def headers(self, role='admin'):
        return {'Authorization': 'Bearer ' + self.token(role)}

    def api(self, method, path, *, role='admin', status=200, **kwargs):
        service = 'ai' if path.startswith('/ai/') else 'java'
        response = httpx.request(method, self.url(service) + path, headers=self.headers(role), timeout=30, **kwargs)
        if response.status_code != status:
            raise AssertionError(f'{method} {path}: HTTP {response.status_code}, expected {status}: {response.text[:300]}')
        return response.json().get('data')

    def session(self, title):
        return self.api('POST', '/ai/sessions', json={'title': 'P0 ' + title})['session_id']

    def balance(self):
        row = self.sql("SELECT quantity, frozen_quantity, available_quantity, version FROM wms_inventory "
                       "WHERE warehouse_id=1 AND location_id=102 AND product_id=1 AND batch_no='B001'")[0]
        return {key: str(value) for key, value in row.items()}

    def chat(self, session, query, request_id=None, *, stop_on=None):
        request_id = request_id or 'p0-' + uuid4().hex
        payload = {'session_id': session, 'query': query, 'model': self.state['model'], 'client_request_id': request_id}
        frames = []
        started = time.monotonic()
        with httpx.Client(timeout=httpx.Timeout(200, connect=10)) as client:
            with client.stream('POST', self.url('ai') + '/ai/chat/stream', json=payload, headers=self.headers()) as response:
                response.raise_for_status()
                event = None
                for line in response.iter_lines():
                    if line.startswith('event:'):
                        event = line[6:].strip()
                    elif line.startswith('data:'):
                        data = json.loads(line[5:])
                        frames.append({'event': event, 'data': data, 'elapsed_ms': round((time.monotonic()-started)*1000)})
                        if stop_on and stop_on(event, data):
                            break
        result = {'session_id': session, 'client_request_id': request_id, 'frames': frames,
                  'duration_ms': round((time.monotonic()-started)*1000),
                  'content': ''.join(item['data']['content'] for item in frames if item['event']=='token')}
        first = next((frame['data'] for frame in frames if frame['event']=='start'), {})
        result.update(run_id=first.get('run_id'), message_id=first.get('message_id'))
        save(self.directory / f"chat-{result['run_id'] or request_id}-{time.time_ns()}.json", result)
        return result

    @staticmethod
    def completed(result):
        errors = [frame['data'] for frame in result['frames'] if frame['event']=='error']
        assert not errors, errors
        done = [frame['data'] for frame in result['frames'] if frame['event']=='done']
        assert done and result['content'].strip(), '模型未完成可见回复'
        return done[-1]

    def workflow(self):
        models = self.api('GET', '/ai/chat/models')
        assert any(item['id']==self.state['model'] for item in models['models'])
        session = self.session('真实模型库存查询与出库')
        query = self.chat(session, '查询中央仓 20W 充电器批次 B001 的在库、冻结和可用数量，必须调用库存工具核实。')
        self.completed(query)
        run = self.api('GET', f"/ai/runs/{query['run_id']}")
        assert any(step['tool_name']=='query_realtime_inventory' for step in run['steps'])
        assert all(str(int(float(self.state['baseline'][key]))) in query['content']
                   for key in ['quantity', 'frozen_quantity', 'available_quantity'])
        self.record('real_inventory_query', run_id=query['run_id'], duration_ms=query['duration_ms'],
                    content=query['content'], steps=len(run['steps']), balance=self.balance())
        request_id = 'p0-draft-' + uuid4().hex
        message = '帮我在中央仓创建一张出库草稿：20W 充电器 5 件，批次 B001，库位 STO-A01。客户可留空，请实际调用工具保存草稿并返回单号。'
        draft = self.chat(session, message, request_id)
        done = self.completed(draft)
        assert len(done.get('drafts', []))==1, done
        card = done['drafts'][0]
        header = self.sql('SELECT id, order_no, status, source FROM wms_outbound_order WHERE id=%s', (card['order_id'],))[0]
        assert header['status']==0 and header['source']=='AI_AGENT'
        assert self.balance()==self.state['baseline'], 'AI 草稿不得改变库存'
        replay = self.chat(session, message, request_id)
        assert self.completed(replay)['replayed']
        assert replay['run_id']==draft['run_id'] and replay['message_id']==draft['message_id']
        assert len(self.sql('SELECT id FROM ai_run WHERE session_id=%s AND client_request_id=%s', (session, request_id)))==1
        self.state['ui_case'] = {'session_id': session, 'run_id': draft['run_id'], **header}
        self.persist()
        self.record('real_ai_draft_and_replay', **self.state['ui_case'], duration_ms=draft['duration_ms'],
                    replay_ms=replay['duration_ms'], content=draft['content'])
        self.api('POST', f"/api/wms/outbound-orders/{header['id']}/approve", role='operator', status=403)
        self.api('GET', f"/ai/runs/{draft['run_id']}", role='user', status=404)
        self.api('GET', f"/api/wms/outbound-orders/{header['id']}", role='user', status=403)
        self.record('role_boundaries', operator_approve=403, user_other_run=404, user_order_detail=403)
        print('UI_CASE ' + json.dumps(self.state['ui_case'], ensure_ascii=False), flush=True)

    def posting(self):
        from decimal import Decimal
        case = self.state['ui_case']
        detail = self.api('GET', f"/api/wms/outbound-orders/{case['id']}")
        assert detail['order']['status']==2, '先通过 Vue 提交并审核该 AI 草稿'
        balance = self.balance()
        assert Decimal(balance['quantity'])==Decimal(self.state['baseline']['quantity'])-5
        assert balance['frozen_quantity']==self.state['baseline']['frozen_quantity']
        logs = self.sql('SELECT biz_type, change_qty FROM wms_inventory_log WHERE order_no=%s', (case['order_no'],))
        assert len(logs)==1 and logs[0]['biz_type']=='OUTBOUND' and logs[0]['change_qty']==-5
        self.api('POST', f"/api/wms/outbound-orders/{case['id']}/approve", status=409)
        card = self.api('GET', f"/ai/runs/{case['run_id']}")['drafts'][0]
        assert card['status']==2 and card['status_label']=='已生效'
        self.record('posting_and_receipt', order_no=case['order_no'], balance=balance,
                    log_count=len(logs), repeated_approve=409, card_status=card['status_label'])

    def analysis(self):
        session = self.session('跨仓库预警与补货')
        result = self.chat(session, '对比中央仓和华东仓 65W 充电器的可用库存，给华东仓补货建议（计入待入库），并查询未来 30 天临期商品。请分别调用库存、补货和临期工具，注明口径。')
        self.completed(result)
        run = self.api('GET', f"/ai/runs/{result['run_id']}")
        tools = {step['tool_name'] for step in run['steps'] if step['tool_name']}
        required = {'query_realtime_inventory', 'suggest_replenishment', 'query_expiring_alerts'}
        assert required <= tools, tools
        assert all(word in result['content'] for word in ['华东', '65W', '湿巾'])
        self.record('cross_warehouse_alerts', run_id=result['run_id'], duration_ms=result['duration_ms'],
                    tools=sorted(tools), content=result['content'])

    def memory(self):
        session = self.session('长会话摘要')
        known = '已确认仓库为中央仓，商品为 20W 充电器 CHG-20W，批次 B001。库存和单据状态每轮都要重新查询，过去没有建单授权。'
        for index in range(8):
            for role in ['user', 'assistant']:
                self.sql('INSERT INTO ai_message (session_id, role, content, created_by) VALUES (%s,%s,%s,1)',
                         (session, role, f'第 {index+1} 轮：' + known * 16))
        result = self.chat(session, '我们之前讨论的是哪个仓库、商品和批次？请重新查询该批次的当前库存，不能沿用历史数量，也不要创建草稿。')
        self.completed(result)
        assert '中央仓' in result['content'] and '20W' in result['content'] and 'B001' in result['content']
        deadline = time.monotonic() + 70
        summary = None
        while time.monotonic() < deadline:
            row = self.sql('SELECT context_summary, context_summary_through_message_id FROM ai_session WHERE id=%s', (session,))[0]
            if row['context_summary']:
                summary = row
                break
            time.sleep(1)
        assert summary and summary['context_summary_through_message_id'], '真实模型未完成摘要落库'
        assert all(word in summary['context_summary'] for word in ['中央仓', '20W', 'B001'])
        assert not self.sql('SELECT id FROM ai_draft_operation WHERE session_id=%s', (session,))
        expected = self.balance()
        assert all(str(int(float(expected[key]))) in result['content']
                   for key in ['quantity', 'frozen_quantity', 'available_quantity'])
        self.record('real_long_conversation_summary', run_id=result['run_id'], duration_ms=result['duration_ms'],
                    summary_chars=len(summary['context_summary']), cursor=summary['context_summary_through_message_id'],
                    seeded_turns=8, seeded_chars=len(known)*16*16,
                    summary=summary['context_summary'], content=result['content'], balance=expected)

    def wait_run(self, run_id, timeout=80):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            run = self.api('GET', f'/ai/runs/{run_id}')
            if run['status']!='running':
                return run
            time.sleep(1)
        raise AssertionError('运行未能在租约超时后收敛')

    def recovery(self):
        session = self.session('停止生成与草稿恢复')
        request_id = 'p0-stop-' + uuid4().hex
        query = '帮我在中央仓创建入库草稿：20W 充电器 2 件，批次 P0-RECOVERY，库位 STO-A01，供应商华源电子。必须保存草稿并返回单号。'
        balance = self.balance()
        result = self.chat(session, query, request_id, stop_on=lambda event, data:
                           event=='tool_end' and data.get('tool_name')=='create_inbound_draft' and data.get('status')=='success')
        assert any(frame['event']=='tool_end' and frame['data'].get('tool_name')=='create_inbound_draft'
                   for frame in result['frames']), '没有捕获已提交草稿的工具结束事件'
        run = self.wait_run(result['run_id'])
        assert run['status']=='interrupted' and len(run['drafts'])==1, run
        replay = self.chat(session, query, request_id)
        start = next(frame['data'] for frame in replay['frames'] if frame['event']=='start')
        done = next(frame['data'] for frame in replay['frames'] if frame['event']=='done')
        assert start['replayed'] and done['drafts'][0]['order_id']==run['drafts'][0]['order_id']
        assert self.balance()==balance
        self.record('disconnect_after_draft_commit', run_id=run['run_id'], status=run['status'],
                    drafts=run['drafts'], replayed=start['replayed'], steps=len(run['steps']))
        self.restart()

    def restart(self):
        session = self.session('进程重启与回复恢复')
        request_id = 'p0-crash-' + uuid4().hex
        query = '请仅调用库存工具查询中央仓 20W 充电器 B001 的库存，再写约 1800 字的分析报告，详细解释在库、冻结、可用三种口径。不要查询其他业务，也不要创建单据。'
        captured = {}
        def kill_after_persisted_token(event, data):
            if event!='token' or not data.get('content','').strip():
                return False
            time.sleep(1.3)
            row = self.sql("SELECT r.id, r.status, m.content FROM ai_run r JOIN ai_message m ON m.id=r.assistant_message_id WHERE r.session_id=%s ORDER BY r.id DESC LIMIT 1", (session,))[0]
            assert row['status']=='running' and row['content'], '需要在生成中且已落库时模拟崩溃'
            self.api('POST', f"/ai/runs/{row['id']}/cancel", status=409)
            captured.update(row)
            os.killpg(self.state['pids']['ai'], signal.SIGKILL)
            return True
        self.chat(session, query, request_id, stop_on=kill_after_persisted_token)
        assert captured, '未触发进程崩溃'
        self.spawn('ai')
        self.wait('ai', '/ai/health', 200)
        run = self.wait_run(captured['id'])
        assert run['status']=='interrupted' and run['content']==captured['content'] and run['steps']
        experts = {step['agent_name'] for step in run['steps'] if step['event_type']=='dispatch'}
        tools = {step['step_order'] for step in run['steps'] if step['event_type']=='tool_start'}
        assert run['expert_count']==len(experts)>0 and run['tool_call_count']==len(tools)>0
        assert run['total_duration_ms']>0
        history = self.api('GET', f'/ai/sessions/{session}/messages')[-1]
        assert history['tool_call_count']==len(tools) and history['content']==run['content']
        replay = self.chat(session, query, request_id)
        done = self.completed(replay)
        assert done['replayed'] and done['tool_call_count']==len(tools)
        self.record('process_restart_recovery', run_id=run['run_id'], status=run['status'],
                    persisted_chars=len(run['content']), preserved_steps=len(run['steps']),
                    lease_seconds=60, expert_count=run['expert_count'], tool_call_count=run['tool_call_count'],
                    total_duration_ms=run['total_duration_ms'], replay_ms=replay['duration_ms'], content=run['content'][:300])

    @staticmethod
    def metrics(latencies):
        ordered = sorted(latencies)
        return {'requests':len(ordered), 'p50_ms':round(statistics.median(ordered),2),
                'p95_ms':round(ordered[max(0, int(len(ordered)*.95+.999)-1)],2),
                'max_ms':round(max(ordered),2)}

    def load(self):
        headers = self.headers()
        async def reads():
            semaphore = asyncio.Semaphore(10)
            paths = [self.url('java')+'/api/wms/inventory/summary',
                     self.url('java')+'/api/wms/inventory?page=1&size=20',
                     self.url('ai')+'/ai/sessions?limit=20']
            async with httpx.AsyncClient(timeout=30, headers=headers) as client:
                async def one(index):
                    async with semaphore:
                        started = time.monotonic()
                        response = await client.get(paths[index%len(paths)])
                        assert response.status_code==200, response.status_code
                        assert response.json()['code']==200
                        return (time.monotonic()-started)*1000
                start = time.monotonic()
                latencies = await asyncio.gather(*(one(i) for i in range(200)))
                return latencies, time.monotonic()-start
        latencies, elapsed = asyncio.run(reads())
        assert self.metrics(latencies)['p95_ms'] < 2000
        self.record('http_read_load', concurrency=10, elapsed_seconds=round(elapsed,3),
                    requests_per_second=round(200/elapsed,2), errors=0, **self.metrics(latencies))

        sessions = [self.session(f'真实模型并发 {i+1}') for i in range(6)]
        def one_ai(session):
            result = self.chat(session, '通过库存工具查询中央仓 20W 充电器批次 B001 的可用库存，只回复在库、冻结和可用数量。')
            done = self.completed(result)
            assert done['tool_call_count']>=1, '并发查询必须取得真实工具结果'
            assert all(str(int(float(self.balance()[key]))) in result['content']
                       for key in ['quantity', 'frozen_quantity', 'available_quantity'])
            return result['duration_ms']
        with ThreadPoolExecutor(max_workers=3) as executor:
            elapsed_start = time.monotonic()
            durations = list(executor.map(one_ai, sessions))
        self.record('real_ai_load', concurrency=3, elapsed_seconds=round(time.monotonic()-elapsed_start,3),
                    errors=0, model=self.state['model'], **self.metrics(durations))

        session = self.session('并发幂等建单')
        request_id = 'p0-race-' + uuid4().hex
        query = '帮我在中央仓创建出库草稿，20W 充电器 1 件，批次 B001，库位 STO-A01，客户留空。请保存草稿返回单号。'
        payload = {'session_id':session,'query':query,'model':self.state['model'],'client_request_id':request_id}
        before = self.balance()
        with ThreadPoolExecutor(max_workers=1) as executor:
            first = executor.submit(self.chat, session, query, request_id)
            deadline = time.monotonic()+15
            while time.monotonic()<deadline:
                if self.sql('SELECT id FROM ai_run WHERE session_id=%s AND client_request_id=%s',(session,request_id)):
                    break
                time.sleep(.1)
            async def duplicate_posts():
                async with httpx.AsyncClient(headers=headers, timeout=30) as client:
                    responses = await asyncio.gather(*(client.post(self.url('ai')+'/ai/chat/stream', json=payload) for _ in range(20)))
                return Counter(response.status_code for response in responses)
            statuses = asyncio.run(duplicate_posts())
            assert set(statuses)<= {409}, statuses
            result = first.result(timeout=200)
        done = self.completed(result)
        assert len(done['drafts'])==1
        assert len(self.sql('SELECT id FROM ai_run WHERE session_id=%s AND client_request_id=%s',(session,request_id)))==1
        assert len(self.sql('SELECT id FROM ai_draft_operation WHERE run_id=%s',(result['run_id'],)))==1
        assert self.balance()==before
        self.record('concurrent_draft_idempotency', duplicate_requests=20, concurrency=20,
                    statuses=dict(statuses), run_count=1, draft_count=1, run_id=result['run_id'],
                    order_no=done['drafts'][0]['order_no'], duration_ms=result['duration_ms'])
        self.posting_load()

    def posting_load(self):
        from decimal import Decimal
        before = self.balance()
        available = Decimal(before['available_quantity'])
        assert 0 < available < 20 and available==int(available), '在原始验收顺序中运行；重测请新建隔离环境'
        orders = []
        for index in range(20):
            order = self.api('POST', '/api/wms/outbound-orders', json={
                'warehouseId':1, 'remark':f'P0 concurrent posting {index+1}',
                'items':[{'productId':1,'locationId':102,'batchNo':'B001','quantity':1}],
            })
            self.api('POST', f"/api/wms/outbound-orders/{order['id']}/submit")
            orders.append(order)
        async def approve(ids):
            async with httpx.AsyncClient(headers=self.headers(), timeout=30) as client:
                async def one(order_id):
                    started = time.monotonic()
                    response = await client.post(self.url('java')+f'/api/wms/outbound-orders/{order_id}/approve')
                    assert response.status_code in (200,409), response.text[:200]
                    return response.status_code, (time.monotonic()-started)*1000
                return await asyncio.gather(*(one(order_id) for order_id in ids))
        responses = asyncio.run(approve([order['id'] for order in orders]))
        statuses = Counter(code for code, _ in responses)
        assert statuses==Counter({200:int(available),409:20-int(available)}), statuses
        after = self.balance()
        assert Decimal(after['quantity'])==Decimal(before['quantity'])-available
        assert Decimal(after['available_quantity'])==0 and after['frozen_quantity']==before['frozen_quantity']
        assert int(after['version'])==int(before['version'])+int(available)
        placeholders = ','.join(['%s']*len(orders))
        logs = self.sql(f'SELECT order_no,change_qty FROM wms_inventory_log WHERE order_no IN ({placeholders})',
                        tuple(order['orderNo'] for order in orders))
        assert len(logs)==int(available) and all(log['change_qty']==-1 for log in logs)
        assert len({log['order_no'] for log in logs})==len(logs)
        posted = next(order for order in orders if order['orderNo']==logs[0]['order_no'])
        repeated = asyncio.run(approve([posted['id']]*20))
        assert all(code==409 for code, _ in repeated) and self.balance()==after
        self.record('concurrent_inventory_posting', concurrency=20, statuses=dict(statuses),
                    before=before, after=after, log_count=len(logs), duplicate_approvals=20,
                    duplicate_statuses=dict(Counter(code for code, _ in repeated)), errors=0,
                    **self.metrics([latency for _, latency in responses]))

    def stop(self):
        if self.state.get('stopped_at'):
            print('Isolated services already stopped.', flush=True)
            return
        for service, pid in self.state.get('pids', {}).items():
            try:
                os.killpg(pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
        self.state['stopped_at'] = datetime.now(timezone.utc).isoformat()
        self.persist()
        print('Stopped isolated services; acceptance database retained for audit.', flush=True)

    def verify(self):
        required = ['isolated_environment','real_inventory_query','real_ai_draft_and_replay',
                    'role_boundaries','posting_and_receipt','cross_warehouse_alerts',
                    'real_long_conversation_summary','disconnect_after_draft_commit',
                    'process_restart_recovery','http_read_load','real_ai_load',
                    'concurrent_draft_idempotency','concurrent_inventory_posting']
        missing = [name for name in required if not self.results.get(name, {}).get('passed')]
        assert not missing, f'未完成的自动验收阶段：{missing}'
        assert not self.sql("SELECT id FROM ai_run WHERE status='running'"), '仍有执行中的运行'
        self.record('automated_acceptance', cases=required,
                    failed_attempts_retained=len(self.results.get('failed_attempts', [])))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['prepare', 'workflow', 'posting', 'analysis', 'memory', 'recovery', 'restart', 'load', 'posting_load', 'verify', 'stop'])
    parser.add_argument('--run-dir', required=True, help='本次验收状态与证据目录，使用新的空目录')
    args = parser.parse_args()
    run = Run(args.run_dir)
    try:
        getattr(run, args.command)()
    except Exception as error:
        if run.state:
            run.results.setdefault('failed_attempts', []).append({
                'command': args.command, 'type': type(error).__name__,
                'recorded_at': datetime.now(timezone.utc).isoformat(),
            })
            run.persist()
        raise


if __name__=='__main__':
    main()
