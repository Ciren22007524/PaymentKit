#!/usr/bin/env python3
"""驗證「docker compose up」起來的收款台：用自動產生的密碼登入、收一筆模擬款、退款。

  python3 scripts/docker_smoke.py            # 預設 http://127.0.0.1:8080
  python3 scripts/docker_smoke.py https://你的網址 cashier密碼 admin密碼
"""
import base64, http.cookiejar, json, re, subprocess, sys, time, urllib.error, urllib.request

base = (sys.argv[1] if len(sys.argv) > 1 else 'http://127.0.0.1:8080').rstrip('/')
if len(sys.argv) > 3:
    passwords = {'cashier': sys.argv[2], 'admin': sys.argv[3]}
else:
    logs = subprocess.run(['docker', 'compose', 'logs', 'app'], capture_output=True, text=True).stdout
    found = dict(re.findall(r'(cashier|admin)\s+/\s+(\S+)', logs))
    assert {'cashier', 'admin'} <= found.keys(), '在 docker compose logs 找不到自動產生的密碼'
    passwords = found

sessions = {}

def request(user, path, method='GET', body=None, expected=200):
    if user not in sessions:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        sessions[user] = [opener, None]
    opener, token = sessions[user]
    headers = {'Authorization': 'Basic ' + base64.b64encode(f'{user}:{passwords[user]}'.encode()).decode()}
    if method != 'GET' and token:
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
    if path == '/session':
        sessions[user][1] = result
    return result

for _ in range(90):
    try:
        request('cashier', '/session'); request('admin', '/session'); break
    except (urllib.error.URLError, ConnectionError, TimeoutError, AssertionError):
        time.sleep(2)
else:
    sys.exit('收款台沒有在時間內啟動')

tx = request('cashier', '/transactions', 'POST', {'amount': 85}, expected=201)
assert request('cashier', f'/transactions/{tx["id"]}/pay', 'POST', {'oneTimeKey': 'mock-approved'})['status'] == 'PAID'
request('cashier', f'/transactions/{tx["id"]}/refund', 'POST', expected=403)
assert request('admin', f'/transactions/{tx["id"]}/refund', 'POST')['status'] == 'REFUNDED'
print('OK：登入、模擬收款、權限檢查與退款都正常')
