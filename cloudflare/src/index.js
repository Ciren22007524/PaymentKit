// Worker 只把請求轉給唯一的收款台容器；所有訪客共用同一個實例。
import { Container, getContainer } from '@cloudflare/containers';

export class PaymentDemo extends Container {
  defaultPort = 8080;
  // 15 分鐘沒有請求就停止；容器磁碟不保留，下次開啟是乾淨的交易紀錄。
  sleepAfter = '15m';
  // 模擬模式不需要對外連線。
  enableInternet = false;
  pingEndpoint = 'login';

  constructor(ctx, env) {
    super(ctx, env);
    this.envVars = {
      LINEPAY_MODE: 'mock',
      SERVER_SERVLET_SESSION_COOKIE_SECURE: 'true',
      DEMO_CASHIER_PASSWORD: env.DEMO_CASHIER_PASSWORD,
      DEMO_ADMIN_PASSWORD: env.DEMO_ADMIN_PASSWORD,
    };
  }
}

export default {
  async fetch(request, env) {
    return getContainer(env.PAYMENT_DEMO, 'shared').fetch(request);
  },
};
