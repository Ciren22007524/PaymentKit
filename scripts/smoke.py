#!/usr/bin/env python3
"""Run the built mock Demo, exercise its HTTP API, and verify process-restart recovery.
Uses only Python's standard library. All data and random credentials are temporary.
"""
import base64
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / 'payment-demo/target/payment-demo-0.1.0-SNAPSHOT.jar'


def main():
    if not JAR.exists():
        raise SystemExit('Build the application first: mvn install')
    with tempfile.TemporaryDirectory(prefix='paymentkit-smoke-') as directory:
        with socket.socket() as probe:
            probe.bind(('127.0.0.1', 0))
            port = probe.getsockname()[1]
        base = f'http://127.0.0.1:{port}'
        passwords = {user: secrets.token_urlsafe(24) for user in ['cashier', 'admin']}
        environment = dict(os.environ, DEMO_CASHIER_PASSWORD=passwords['cashier'],
                           DEMO_ADMIN_PASSWORD=passwords['admin'], LINEPAY_MODE='mock',
                           DEMO_DB_URL=f'jdbc:h2:file:{directory}/db;DB_CLOSE_ON_EXIT=FALSE',
                           SERVER_ADDRESS='127.0.0.1', PORT=str(port))
        java = str(Path(os.environ['JAVA_HOME']) / 'bin/java') if os.environ.get('JAVA_HOME') else 'java'
        log_path = Path(directory) / 'server.log'
        process = None
        sessions = {}

        def request(user, path, method='GET', body=None, expected=200, csrf=True):
            if user not in sessions:
                opener = urllib.request.build_opener(urllib.request.ProxyHandler({}),
                    urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
                sessions[user] = [opener, None]
            opener, token = sessions[user]
            headers = {'Authorization': 'Basic ' + base64.b64encode(f'{user}:{passwords[user]}'.encode()).decode()}
            if method != 'GET' and csrf and token:
                headers[token['csrfHeader']] = token['csrfToken']
            if body is not None:
                headers['Content-Type'] = 'application/json'
            req = urllib.request.Request(base + '/api' + path, method=method, headers=headers,
                data=None if body is None else json.dumps(body).encode())
            try:
                with opener.open(req, timeout=10) as response:
                    status, payload = response.status, response.read()
            except urllib.error.HTTPError as error:
                status, payload = error.code, error.read()
            assert status == expected, f'{method} {path}: expected {expected}, got {status}'
            result = json.loads(payload) if payload else None
            if path == '/session' and status == 200:
                sessions[user][1] = result
            return result

        def start():
            nonlocal process
            sessions.clear()
            log = log_path.open('ab')
            process = subprocess.Popen([java, '-jar', str(JAR)], cwd=directory,
                                       env=environment, stdout=log, stderr=subprocess.STDOUT)
            log.close()
            for _ in range(120):
                if process.poll() is not None:
                    raise AssertionError('Demo startup failed; see configuration and required passwords')
                try:
                    request('cashier', '/session')
                    request('admin', '/session')
                    return
                except (urllib.error.URLError, TimeoutError, ConnectionError):
                    time.sleep(.25)
            raise AssertionError('Demo readiness timed out')

        def crash():
            # SIGKILL: no shutdown hook runs, so only data already written to the file survives.
            nonlocal process
            process.kill()
            process.wait(timeout=15)
            process = None

        def stop():
            nonlocal process
            if process is not None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=5)
                process = None

        try:
            start()
            request('cashier', '/transactions', 'POST', {'amount': 85}, expected=401, csrf=False)
            tx = request('cashier', '/transactions', 'POST', {'amount': 85}, expected=201)
            paid = request('cashier', f'/transactions/{tx["id"]}/pay', 'POST', {'oneTimeKey': 'mock-approved'})
            assert paid['status'] == 'PAID' and paid['amount'] == 85 and paid['mode'] == 'mock'
            duplicate = request('cashier', f'/transactions/{tx["id"]}/pay', 'POST', {'oneTimeKey': 'mock-mismatch'})
            assert duplicate['platformTransactionId'] == paid['platformTransactionId'] and duplicate['status'] == 'PAID'
            request('cashier', f'/transactions/{tx["id"]}/refund', 'POST', expected=403)
            refunded = request('admin', f'/transactions/{tx["id"]}/refund', 'POST')
            assert refunded['status'] == 'REFUNDED' and refunded['refundOperator'] == 'admin'
            request('admin', f'/transactions/{tx["id"]}/refund', 'POST', expected=409)
            pending = request('cashier', '/transactions', 'POST', {'amount': 85}, expected=201)
            path = f'/transactions/{pending["id"]}'
            assert request('cashier', path+'/pay', 'POST', {'oneTimeKey': 'mock-timeout'})['status'] == 'PAYMENT_PENDING'
            crash()
            start()
            recovered = request('cashier', path)
            assert recovered['orderId'] == pending['orderId'] and recovered['status'] == 'PAYMENT_PENDING'
            assert request('cashier', path+'/reconcile', 'POST')['status'] == 'PAYMENT_PENDING'
            assert request('cashier', path+'/pay', 'POST', {'oneTimeKey': 'mock-approved'})['status'] == 'PAYMENT_PENDING'
            assert request('cashier', f'/transactions/{tx["id"]}')['status'] == 'REFUNDED'
            stop()
            log_text = log_path.read_text()
            assert 'mock-approved' not in log_text and 'mock-timeout' not in log_text
            print('HTTP smoke passed: 85 TWD payment, duplicate protection, CSRF, refund authorization, refund, restart after a crash, pending reconciliation, no payment-code logs.')
        finally:
            stop()


if __name__ == '__main__':
    main()
