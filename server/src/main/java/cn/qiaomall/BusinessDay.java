package cn.qiaomall;

import java.time.*;

final class BusinessDay {
  static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  private static final long DAY = Duration.ofDays(1).toMillis();

  private BusinessDay() {}

  static long refundUntil(long paidAt) {
    return paidAt + DAY;
  }

  // Every payment on D retains its full refund window. The whole cohort closes at D+2 00:00.
  static long settlementAt(long paidAt) {
    return Instant.ofEpochMilli(refundUntil(paidAt))
        .atZone(ZONE)
        .toLocalDate()
        .plusDays(1)
        .atStartOfDay(ZONE)
        .toInstant()
        .toEpochMilli();
  }

  static long midnight(long time) {
    return Instant.ofEpochMilli(time)
        .atZone(ZONE)
        .toLocalDate()
        .atStartOfDay(ZONE)
        .toInstant()
        .toEpochMilli();
  }
}
