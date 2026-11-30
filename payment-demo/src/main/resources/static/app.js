'use strict';
const $ = id => document.getElementById(id);
let session, active, stream, scanTimer, polling, cameraGeneration = 0;
const labels = {CREATED:'待掃碼', PAYMENT_PENDING:'付款確認中', PAID:'已付款', DECLINED:'付款失敗', AMOUNT_MISMATCH:'金額異常，需人工處理', REFUND_PENDING:'退款確認中', REFUND_MISMATCH:'退款金額異常，需人工處理', REFUNDED:'已退款', REFUND_DECLINED:'退款拒絕，原款仍已付'};
function error(message) { $('error').textContent = message; $('error').hidden = !message; }
async function api(path, method = 'GET', body) {
  const headers = {'Content-Type':'application/json'};
  if (method !== 'GET') headers[session.csrfHeader] = session.csrfToken;
  const response = await fetch('/api' + path, {method, headers, credentials:'same-origin', redirect:'error', body:body === undefined ? undefined : JSON.stringify(body)});
  if (!response.ok) {
    if (response.status === 401 || response.status === 403) throw new Error('登入已過期或無操作權限，請重新登入。');
    const data = await response.json().catch(() => ({}));
    throw new Error(data.error || '操作失敗，請查詢原交易狀態。');
  }
  return response.json();
}
async function act(button, task) {
  button.disabled = true; error('');
  try { await task(); } catch (e) { error(e.message); } finally { button.disabled = false; }
}
function stopCamera() {
  cameraGeneration++;
  if (stream) stream.getTracks().forEach(track => track.stop());
  stream = null; clearTimeout(scanTimer); $('preview').srcObject = null;
  $('preview').hidden = true; $('stop-camera').hidden = true;
}
function select(tx) {
  active = tx; $('payment').hidden = tx.status !== 'CREATED';
  $('current-order').textContent = `NT$ ${tx.amount} · ${tx.orderId}`;
  $('code').value = ''; stopCamera();
}
async function submitCode(value, expectedId = active?.id) {
  if (!active || active.id !== expectedId || active.status !== 'CREATED') throw new Error('請先建立或選取待掃碼交易。');
  const id = active.id;
  $('code').value = ''; stopCamera();
  // Hide the submission controls before the request. A lost response must be reconciled, not resubmitted.
  $('payment').hidden = true;
  try { select(await api(`/transactions/${id}/pay`, 'POST', {oneTimeKey:value})); }
  finally { value = ''; await refresh(); }
}
const onlineLabels = {Credit:'信用卡', ATM:'ATM 轉帳', CVS:'超商代碼'};
async function refreshOnline() {
  if (!session.onlineMethods.length) return;
  const rows = await api('/online/orders');
  const container = $('online-orders');
  container.replaceChildren();
  if (!rows.length) container.textContent = '尚無網路訂單。';
  for (const order of rows) {
    const row = document.createElement('article');
    row.className = 'transaction';
    const title = document.createElement('p');
    title.textContent = `NT$ ${order.amount} · ${onlineLabels[order.method]} · ${order.status === 'PAID' ? '已付款' : '待付款確認'} · ${order.id}`;
    row.append(title);
    if (order.status !== 'PAID') {
      const link = document.createElement('a');
      link.href = order.checkoutUrl;
      link.textContent = '開啟結帳連結';
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      const query = document.createElement('button');
      query.type = 'button'; query.className = 'secondary'; query.textContent = '查詢原訂單';
      query.addEventListener('click', () => act(query, async () => {
        await api(`/online/orders/${order.id}/reconcile`, 'POST');
        await refreshOnline();
      }));
      if (order.checkoutAvailable) row.append(link);
      row.append(query);
    }
    container.append(row);
  }
}
$('online-form').addEventListener('submit', event => {
  event.preventDefault();
  act(event.submitter, async () => {
    await api('/online/orders', 'POST', {amount:Number($('online-amount').value), method:$('online-method').value});
    await refreshOnline();
  });
});
async function refresh() {
  await refreshOnline();
  const rows = await api('/transactions');
  const container = $('transactions'); container.replaceChildren();
  if (!rows.length) container.textContent = '尚無交易。';
  for (const tx of rows) {
    const article = document.createElement('article'); article.className = 'transaction';
    const top = document.createElement('div'); top.className = 'transaction-top';
    const amount = document.createElement('strong'); amount.textContent = `NT$ ${tx.amount}`;
    const status = document.createElement('span'); status.className = 'status'; status.textContent = labels[tx.status] || tx.status;
    if (tx.status.includes('PENDING')) status.classList.add('pending');
    if (['PAID','REFUNDED'].includes(tx.status)) status.classList.add('success');
    if (['DECLINED','AMOUNT_MISMATCH','REFUND_MISMATCH','REFUND_DECLINED'].includes(tx.status)) status.classList.add('danger');
    top.append(amount, status); article.append(top);
    for (const text of [tx.orderId, `${new Date(tx.createdAt).toLocaleString('zh-TW')} · ${tx.mode.toUpperCase()} · ${tx.operatorName}`, tx.platformTransactionId ? `平台交易：${tx.platformTransactionId}` : '', tx.refundTransactionId ? `退款交易：${tx.refundTransactionId}` : '']) {
      if (text) { const p = document.createElement('p'); p.textContent = text; article.append(p); }
    }
    const button = (text, task) => { const b = document.createElement('button'); b.type = 'button'; b.className = 'secondary'; b.textContent = text; b.addEventListener('click', () => act(b, task)); article.append(b); };
    if (tx.status === 'CREATED' && tx.mode === session.mode) button('選取並掃碼', async () => select(tx));
    if (tx.status.includes('PENDING') && tx.mode === session.mode) button('查詢原交易', async () => { await api(`/transactions/${tx.id}/reconcile`, 'POST'); await refresh(); });
    if (session.admin && tx.status === 'PAID' && tx.mode === session.mode) button('全額退款', async () => {
      if (confirm(`確認退還 NT$ ${tx.amount}？\n${tx.orderId}`)) { await api(`/transactions/${tx.id}/refund`, 'POST'); await refresh(); }
    });
    container.append(article);
  }
  if (active) { const current = rows.find(tx => tx.id === active.id); if (current && current.status !== active.status) select(current); }
}
$('amount-form').addEventListener('submit', event => {
  event.preventDefault(); stopCamera();
  act(event.submitter, async () => { select(await api('/transactions','POST',{amount:Number($('amount').value)})); await refresh(); });
});
$('code-form').addEventListener('submit', event => { event.preventDefault(); act(event.submitter, () => submitCode($('code').value.trim())); });
$('refresh').addEventListener('click', event => act(event.currentTarget, refresh));
$('stop-camera').addEventListener('click', stopCamera);
$('camera').addEventListener('click', event => act(event.currentTarget, async () => {
  if (!active || active.status !== 'CREATED') throw new Error('請先選取待掃碼交易。');
  const orderId = active.id;
  if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) throw new Error('鏡頭需要 HTTPS。請使用手動輸入。');
  if (!('BarcodeDetector' in window)) throw new Error('此瀏覽器未支援掃碼。請使用手動輸入或外接掃描器。');
  const supported = await BarcodeDetector.getSupportedFormats();
  const formats = ['qr_code','code_128','ean_13'].filter(f => supported.includes(f));
  if (!formats.length) throw new Error('沒有可用的掃碼格式，請手動輸入。');
  stopCamera();
  const generation = cameraGeneration;
  const candidate = await navigator.mediaDevices.getUserMedia({video:{facingMode:{ideal:'environment'}},audio:false});
  if (generation !== cameraGeneration || active?.id !== orderId || active?.status !== 'CREATED') { candidate.getTracks().forEach(track => track.stop()); return; }
  stream = candidate;
  $('preview').srcObject = stream; $('preview').hidden = false; $('stop-camera').hidden = false;
  await $('preview').play();
  const detector = new BarcodeDetector({formats});
  async function scan() {
    if (!stream || generation !== cameraGeneration || active?.id !== orderId) return;
    try {
      const codes = await detector.detect($('preview'));
      if (!stream || generation !== cameraGeneration || active?.id !== orderId) return;
      if (codes.length) { await submitCode(codes[0].rawValue, orderId); return; }
      if (stream) scanTimer = setTimeout(scan, 250);
    } catch (e) { if (generation === cameraGeneration) { stopCamera(); error(e.message); } }
  }
  scan();
}));
window.addEventListener('pagehide', () => { stopCamera(); clearInterval(polling); });
document.addEventListener('visibilitychange', () => { if (document.hidden) stopCamera(); });
(async () => {
  try {
    session = await api('/session'); $('operator').textContent = session.user;
    $('mode').textContent = session.mode === 'mock' ? '模擬模式 · 不會扣款。可用 mock-approved、mock-declined、mock-timeout、mock-mismatch 測試。' : 'Sandbox 模式 · 僅使用官方測試付款碼，不代表正式收款。';
    $('offline-checkout').hidden = session.mode === 'disabled';
    $('create-offline').disabled = session.mode === 'disabled';
    if (session.mode === 'disabled') $('mode').textContent = '門市收款已停用。';
    if (session.onlineMethods.length) {
      $('online-checkout').hidden = false;
      $('online-method').replaceChildren(...session.onlineMethods.map(method => new Option(onlineLabels[method], method)));
    }
    await refresh(); polling = setInterval(() => { if (!document.hidden) refresh().catch(e => error(e.message)); }, 5000);
  } catch (e) { error(e.message); }
})();
