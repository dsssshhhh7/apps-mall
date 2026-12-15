package cn.qiaomall;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

final class Models {
  private Models() {}

  record Identity(String id, String name, String role, String storeId) {
    boolean storeStaff() {
      return "CLERK".equals(role) || "PARTNER".equals(role);
    }

    boolean isAdmin() {
      return "ADMIN".equals(role);
    }

    boolean isMember() {
      return "MEMBER".equals(role);
    }
  }

  record Session(String token, Identity user) {}

  record Item(
      String id,
      String kind,
      String name,
      String spec,
      String description,
      String image,
      int priceFen,
      int points,
      int stock,
      String method,
      boolean listed,
      int tierYuan,
      long createdAt) {}

  record Store(
      String id,
      String name,
      String city,
      String address,
      String hours,
      double latitude,
      double longitude,
      String image) {}

  record Banner(String itemId, String title, String video, String poster, boolean enabled) {}

  record Home(Banner banner, List<Item> featured) {}

  record Options(
      @NotNull @Size(max = 64) String styleCode,
      @Min(0) @Max(3650) int validDays,
      @NotNull @Size(max = 120) String certificateNo,
      @NotNull @Size(max = 512) String certificateImage,@Size(max=1200) String packList){
    Options(String styleCode,int validDays,String certificateNo,String certificateImage){this(styleCode,validDays,certificateNo,certificateImage,"");}
  }

  static final Options DEFAULT_OPTIONS = new Options("", 0, "", "");

  record ItemForm(
      @Pattern(regexp = "SALE|GIFT") @NotNull String kind,
      @NotBlank @Size(max = 80) String name,
      @NotBlank @Size(max = 80) String spec,
      @NotNull @Size(max = 1000) String description,
      @NotBlank @Size(max = 512) String image,
      @Min(0) @Max(10000000) int priceFen,
      @Min(0) @Max(10000000) int points,
      @Min(0) @Max(9999999) int stock,
      @Pattern(regexp = "SHIP|PICKUP|SERVICE") @NotNull String method,
      boolean listed,
      @Min(0) int tierYuan,
      @NotNull @Size(max = 200) List<@NotBlank String> storeIds,
      @Min(0) Integer expectedStock,
      @Size(max = 40) String merchantId,
      @Valid Options options) {
    ItemForm(
        String kind,
        String name,
        String spec,
        String description,
        String image,
        int priceFen,
        int points,
        int stock,
        String method,
        boolean listed,
        int tierYuan,
        List<String> storeIds,
        Integer expectedStock,
        String merchantId) {
      this(
          kind,
          name,
          spec,
          description,
          image,
          priceFen,
          points,
          stock,
          method,
          listed,
          tierYuan,
          storeIds,
          expectedStock,
          merchantId,
          null);
    }
  }

  record StoreForm(
      @NotBlank @Size(max = 80) String name,
      @NotBlank @Size(max = 40) String city,
      @NotBlank @Size(max = 220) String address,
      @NotBlank @Size(max = 80) String hours,
      @DecimalMin("-90") @DecimalMax("90") double latitude,
      @DecimalMin("-180") @DecimalMax("180") double longitude,
      @NotBlank @Size(max = 512) String image) {}

  record HomeForm(
      @Size(max = 40) String itemId,
      @NotBlank @Size(max = 60) String title,
      @Size(max = 512) @NotNull String video,
      @Size(max = 512) @NotNull String poster,
      boolean enabled,
      @NotNull @Size(max = 40) List<@NotBlank String> featuredIds) {}

  record BuyLine(
      @NotBlank @Size(max = 40) String itemId,
      @Min(1) @Max(99) int quantity,
      @Min(0) int expectedPriceFen,
      @Min(0) int expectedPoints) {}

  record Checkout(
      @NotBlank @Size(max = 72) String requestKey,
      @Size(min = 1, max = 30) @NotNull List<@Valid BuyLine> lines,
      @Size(max = 40) String storeId,
      @Size(max = 50) String receiver,
      @Size(max = 30) String phone,
      @Size(max = 240) String address) {}

  record OrderRow(
      String id,
      String memberId,
      String kind,
      String status,
      String method,
      int amountFen,
      int points,
      String storeId,
      String storeName,
      String receiver,
      String phone,
      String address,
      String redeemCode,
      String tracking,
      long createdAt,
      Long paidAt,
      Long verifiedAt,
      Long eligibleAt) {
    @com.fasterxml.jackson.annotation.JsonProperty
    Long refundUntil() {
      return paidAt == null ? null : BusinessDay.refundUntil(paidAt);
    }
  }

  record OrderLine(
      String itemId,
      String name,
      String spec,
      String image,
      int priceFen,
      int points,
      int quantity,
      long capPoints) {}

  record Event(String status, String actor, long occurredAt) {}

  record Parcel(String merchantId, String merchantName, String tracking, Long shippedAt) {}

  record RefundLine(@NotBlank @Size(max = 40) String itemId, @Min(1) @Max(99) int quantity) {}

  record RefundForm(
      @NotBlank @Size(max = 60) String requestKey,
      @NotNull @Size(min = 1, max = 30) List<@Valid RefundLine> lines) {}

  record RefundRecord(String id, int amountFen, long requestedAt, Long completedAt) {}

  record OrderDetail(
      OrderRow order,
      List<OrderLine> lines,
      List<Event> events,
      List<Parcel> parcels,
      List<RefundRecord> refunds,
      List<RefundLine> returned,
      Long voucherExpiresAt,
      List<Kit> kits,
      long serverTime,
      Store pickupStore,
      List<String> unassignedItemIds) {}

  record Kit(String itemId,String contents){}

  record Entry(
      long changePoints, long balance, String reason, String referenceId, long createdAt) {}

  record Member(String id, String name, long points, long createdAt) {}

  record Income(
      String kind,
      long gross,
      long redeemable,
      long channelTenths,
      long reservedTenths,
      long dueAt,
      long postedAt,
      String reason,
      String referenceId) {}

  record IncomeTotals(long distributed, long channelTenths, long reservedTenths) {}

  record Wallet(
      long balance,
      long capPoints,
      List<Entry> entries,
      IncomeTotals totals,
      List<Income> incomes) {}

  record StaffLogin(
      @NotBlank @Size(max = 80) String login, @NotBlank @Size(max = 100) String password) {}

  record WxLogin(@NotBlank @Size(max = 256) String code) {}

  record Action(
      @NotBlank @Size(max = 20) String action,
      @Size(max = 120) String value,
      @Size(max = 40) String merchantId) {}

  record PointGrant(
      @Min(1) @Max(1000000) int points,
      @NotBlank @Size(max = 120) String reason,
      @NotBlank @Size(max = 60) String requestKey) {}

  record ClerkForm(
      @NotBlank @Size(max = 80) String login,
      @NotBlank @Size(max = 80) String name,
      @Size(min = 10, max = 64) @NotNull String password,
      @NotBlank String storeId) {}
}
