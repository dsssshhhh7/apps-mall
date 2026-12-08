package cn.qiaomall;

import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class VoucherExpiry {
  final Orders orders;
  final JdbcClient db;
  final Clock clock;

  VoucherExpiry(Orders orders, JdbcClient db, Clock clock) {
    this.orders = orders;
    this.db = db;
    this.clock = clock;
  }

  @Scheduled(fixedDelay = 60000, initialDelay = 1000)
  void release() {
    var due =
        db.sql(
                "SELECT t.order_id FROM voucher_term t JOIN mall_order o ON o.id=t.order_id WHERE"
                    + " t.expires_at<=? AND o.status='WAIT_VERIFY' ORDER BY t.expires_at,t.order_id"
                    + " LIMIT 500")
            .param(clock.millis())
            .query(String.class)
            .list();
    due.forEach(orders::expireVoucher);
  }
}
