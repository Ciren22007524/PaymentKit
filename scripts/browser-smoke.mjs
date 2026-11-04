import {fileURLToPath, pathToFileURL} from 'node:url';
import {createServer} from 'node:net';
const {chromium} = await import(process.env.PLAYWRIGHT_CORE_PATH ? pathToFileURL(process.env.PLAYWRIGHT_CORE_PATH).href : 'playwright-core');
import {spawn} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {mkdtemp, mkdir, rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import path from 'node:path';
import assert from 'node:assert/strict';
const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const probe=createServer();await new Promise(resolve=>probe.listen(0,'127.0.0.1',resolve));
const port=probe.address().port;await new Promise(resolve=>probe.close(resolve));
const origin=`http://127.0.0.1:${port}`;
const temp=await mkdtemp(path.join(tmpdir(),'paymentkit-browser-'));
const password=randomBytes(24).toString('base64url');
const adminPassword=randomBytes(24).toString('base64url');
const app=spawn(process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME,'bin/java') : 'java',['-jar',path.join(root,'payment-demo/target/payment-demo-0.1.0-SNAPSHOT.jar')],{
 cwd:temp,env:{...process.env,DEMO_CASHIER_PASSWORD:password,DEMO_ADMIN_PASSWORD:adminPassword,LINEPAY_MODE:'mock',PORT:String(port),SERVER_ADDRESS:'127.0.0.1',DEMO_DB_URL:`jdbc:h2:file:${temp}/db;DB_CLOSE_ON_EXIT=FALSE`},stdio:['ignore','pipe','pipe']});
let logs='';app.stdout.on('data',d=>logs+=d);app.stderr.on('data',d=>logs+=d);
let browser;
try {
 let ready=false;
 for(let i=0;i<120;i++){
  if(app.exitCode!==null)throw new Error('Application exited during startup');
  try{const r=await fetch(origin+'/login');if(r.ok){ready=true;break;}}catch{}
  await new Promise(r=>setTimeout(r,250));
 }
 assert(ready,'startup timeout');
 browser=await chromium.launch({executablePath:process.env.CHROMIUM_EXECUTABLE || '/usr/bin/chromium',headless:true,args:['--no-sandbox','--disable-dev-shm-usage']});
 const context=await browser.newContext({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
 const page=await context.newPage();const errors=[];page.on('pageerror',e=>errors.push(e.message));
 await page.goto(origin+'/');
 await page.locator('#username').fill('cashier');await page.locator('#password').fill(password);await page.getByRole('button',{name:'Sign in'}).click();
 await page.getByRole('heading',{name:'手機就是收款台。'}).waitFor();
 await page.locator('#amount').fill('85');await page.getByRole('button',{name:'建立交易',exact:true}).click();
 await page.locator('#code').waitFor({state:'visible'});await page.locator('#code').fill('mock-approved');await page.getByRole('button',{name:'送出付款'}).click();
 await page.getByText('已付款',{exact:true}).waitFor();assert.equal(await page.locator('#code').inputValue(),'');
 assert.equal(await page.getByRole('button',{name:'全額退款'}).count(),0);
 assert(await page.evaluate(()=>document.body.scrollWidth<=window.innerWidth),'mobile horizontal overflow');
 if(process.env.SCREENSHOT_PATH){await mkdir(path.dirname(process.env.SCREENSHOT_PATH),{recursive:true});await page.screenshot({path:process.env.SCREENSHOT_PATH,fullPage:true});}
 await page.locator('#amount').fill('85');await page.getByRole('button',{name:'建立交易',exact:true}).click();
 await page.locator('#code').waitFor({state:'visible'});await page.locator('#code').fill('mock-timeout');await page.getByRole('button',{name:'送出付款'}).click();
 await page.getByText('付款確認中',{exact:true}).waitFor();await page.reload();await page.getByText('付款確認中',{exact:true}).waitFor();
 await page.getByRole('button',{name:'查詢原交易'}).click();await page.getByText('付款確認中',{exact:true}).waitFor();
 const admin=await browser.newContext({viewport:{width:390,height:844},isMobile:true});const ap=await admin.newPage();ap.on('pageerror',e=>errors.push(e.message));
 await ap.goto(origin+'/');await ap.locator('#username').fill('admin');await ap.locator('#password').fill(adminPassword);await ap.getByRole('button',{name:'Sign in'}).click();
 await ap.getByRole('button',{name:'全額退款'}).waitFor();ap.once('dialog',d=>d.accept());await ap.getByRole('button',{name:'全額退款'}).click();await ap.getByText('已退款',{exact:true}).waitFor();
 // Synthetic camera verifies the shared submission route and stale scan protection.
 await page.addInitScript(() => {
   window.BarcodeDetector=class {
     static async getSupportedFormats(){return ['qr_code','code_128'];}
     async detect(){if(window.__delayScan)return new Promise(resolve=>{window.__resolveScan=resolve;});return [{rawValue:'mock-approved'}];}
   };
   navigator.mediaDevices.getUserMedia=async()=>document.createElement('canvas').captureStream();
   HTMLMediaElement.prototype.play=async()=>{};
 });
 await page.reload();await page.locator('#amount').fill('85');await page.getByRole('button',{name:'建立交易',exact:true}).click();
 await page.locator('#code').waitFor({state:'visible'});await page.getByRole('button',{name:'開啟手機鏡頭'}).click();
 await page.getByText('已付款',{exact:true}).waitFor();
 await page.locator('#amount').fill('85');await page.getByRole('button',{name:'建立交易',exact:true}).click();
 await page.locator('#code').waitFor({state:'visible'});await page.evaluate(()=>{window.__delayScan=true;});
 await page.getByRole('button',{name:'開啟手機鏡頭'}).click();await page.waitForFunction(()=>typeof window.__resolveScan==='function');
 const previousOrder=await page.locator('#current-order').textContent();
 await page.getByRole('button',{name:'建立交易',exact:true}).click();
 await page.waitForFunction(previous=>document.getElementById('current-order').textContent!==previous,previousOrder);
 await page.locator('#code').waitFor({state:'visible'});
 const newOrder=await page.locator('#current-order').textContent();
 await page.evaluate(()=>window.__resolveScan([{rawValue:'mock-approved'}]));
 await page.waitForTimeout(400);
 assert.equal(await page.locator('#current-order').textContent(),newOrder);
 assert.equal(await page.locator('#payment').isVisible(),true,'stale camera result must not pay new order');
 assert.deepEqual(errors,[]);assert(!logs.includes('mock-approved')&&!logs.includes('mock-timeout'),'payment-code log leakage');
 console.log('Mobile Chromium smoke passed: form login, 85 TWD mock payment, role-based refund UI, timeout refresh/query, admin refund, synthetic camera scan/stale-result protection, no overflow or JavaScript errors. Physical camera not tested.');
}finally{
 if(browser)await browser.close();if(app.exitCode===null){app.kill('SIGTERM');await new Promise(resolve=>app.once('exit',resolve));}await rm(temp,{recursive:true,force:true});
}
