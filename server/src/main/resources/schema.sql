CREATE TABLE IF NOT EXISTS mall_schema_step (name VARCHAR(60) PRIMARY KEY);
CREATE TABLE IF NOT EXISTS mall_store (
  id VARCHAR(40) PRIMARY KEY, name VARCHAR(80) NOT NULL, city VARCHAR(40) NOT NULL,
  address VARCHAR(220) NOT NULL, hours VARCHAR(80) NOT NULL, latitude DOUBLE NOT NULL,
  longitude DOUBLE NOT NULL, image VARCHAR(512) NOT NULL
);
CREATE TABLE IF NOT EXISTS mall_item (
  id VARCHAR(40) PRIMARY KEY, kind VARCHAR(12) NOT NULL, name VARCHAR(80) NOT NULL,
  spec VARCHAR(80) NOT NULL, description VARCHAR(1000) NOT NULL, image VARCHAR(512) NOT NULL,
  price_fen INT NOT NULL, points INT NOT NULL, stock INT NOT NULL,
  method VARCHAR(16) NOT NULL, listed BOOLEAN NOT NULL, tier_yuan INT NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL, INDEX idx_item_list(kind,listed,created_at)
);
CREATE TABLE IF NOT EXISTS item_store (
  item_id VARCHAR(40) NOT NULL, store_id VARCHAR(40) NOT NULL, PRIMARY KEY(item_id,store_id),
  FOREIGN KEY(item_id) REFERENCES mall_item(id), FOREIGN KEY(store_id) REFERENCES mall_store(id)
);
CREATE TABLE IF NOT EXISTS item_kit (
 item_id VARCHAR(40) PRIMARY KEY,contents VARCHAR(1200) NOT NULL,FOREIGN KEY(item_id) REFERENCES mall_item(id)
);
CREATE TABLE IF NOT EXISTS item_options (
  item_id VARCHAR(40) PRIMARY KEY,style_code VARCHAR(64) NOT NULL,valid_days INT NOT NULL,
  certificate_no VARCHAR(120) NOT NULL,certificate_image VARCHAR(512) NOT NULL,
  INDEX idx_item_style(style_code,item_id),FOREIGN KEY(item_id) REFERENCES mall_item(id)
);
CREATE TABLE IF NOT EXISTS import_guard (kind VARCHAR(12) PRIMARY KEY);
CREATE TABLE IF NOT EXISTS item_import_code (
  kind VARCHAR(12) NOT NULL, sku VARCHAR(100) NOT NULL, item_id VARCHAR(40) NOT NULL UNIQUE,
  PRIMARY KEY(kind,sku), FOREIGN KEY(item_id) REFERENCES mall_item(id)
);
CREATE TABLE IF NOT EXISTS home_content (
  id INT PRIMARY KEY, item_id VARCHAR(40), title VARCHAR(60) NOT NULL,
  video VARCHAR(512) NOT NULL, poster VARCHAR(512) NOT NULL, enabled BOOLEAN NOT NULL
);
CREATE TABLE IF NOT EXISTS rule_draft (
  tier_yuan INT PRIMARY KEY, multiple INT NOT NULL, updated_at BIGINT NOT NULL, actor_id VARCHAR(40) NOT NULL
);
CREATE TABLE IF NOT EXISTS featured_item (
  item_id VARCHAR(40) PRIMARY KEY, sort_order INT NOT NULL, FOREIGN KEY(item_id) REFERENCES mall_item(id)
);
CREATE TABLE IF NOT EXISTS mall_member (
  id VARCHAR(40) PRIMARY KEY, open_id VARCHAR(128) NOT NULL UNIQUE, name VARCHAR(80) NOT NULL,
  points BIGINT NOT NULL DEFAULT 0, created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS mall_staff (
  id VARCHAR(40) PRIMARY KEY, login VARCHAR(80) NOT NULL UNIQUE, password_hash VARCHAR(100) NOT NULL,
  name VARCHAR(80) NOT NULL, store_id VARCHAR(40), FOREIGN KEY(store_id) REFERENCES mall_store(id)
);
CREATE TABLE IF NOT EXISTS finance_staff (id VARCHAR(40) PRIMARY KEY,FOREIGN KEY(id) REFERENCES mall_staff(id));
CREATE TABLE IF NOT EXISTS mall_merchant (
  id VARCHAR(40) PRIMARY KEY, FOREIGN KEY(id) REFERENCES mall_staff(id)
);
CREATE TABLE IF NOT EXISTS item_merchant (
  item_id VARCHAR(40) PRIMARY KEY, merchant_id VARCHAR(40) NOT NULL,
  FOREIGN KEY(item_id) REFERENCES mall_item(id), FOREIGN KEY(merchant_id) REFERENCES mall_merchant(id)
);
CREATE TABLE IF NOT EXISTS member_account (
  member_id VARCHAR(40) PRIMARY KEY, login VARCHAR(48) NOT NULL UNIQUE, password_hash VARCHAR(100) NOT NULL,
  FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS legacy_member (
  legacy_no VARCHAR(60) PRIMARY KEY,name VARCHAR(80) NOT NULL,phone_tail VARCHAR(4) NOT NULL,opening_points BIGINT NOT NULL,
  member_id VARCHAR(40) UNIQUE,activation_hash CHAR(64) UNIQUE,imported_at BIGINT NOT NULL,claimed_at BIGINT,actor VARCHAR(80) NOT NULL,
  INDEX idx_legacy_tail(phone_tail,legacy_no),FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS member_address (
  id VARCHAR(40) PRIMARY KEY, member_id VARCHAR(40) NOT NULL, receiver VARCHAR(50) NOT NULL,
  phone VARCHAR(11) NOT NULL, address VARCHAR(240) NOT NULL, is_default BOOLEAN NOT NULL, edited_at BIGINT NOT NULL,
  INDEX idx_address_member(member_id,is_default,edited_at), FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS mall_session (
  token_hash CHAR(64) PRIMARY KEY, member_id VARCHAR(40), staff_id VARCHAR(40), expires_at BIGINT NOT NULL,
  FOREIGN KEY(member_id) REFERENCES mall_member(id), FOREIGN KEY(staff_id) REFERENCES mall_staff(id)
);
CREATE TABLE IF NOT EXISTS mall_order (
  id VARCHAR(36) PRIMARY KEY, member_id VARCHAR(40) NOT NULL, request_key VARCHAR(72) NOT NULL,
  kind VARCHAR(12) NOT NULL, status VARCHAR(24) NOT NULL, method VARCHAR(16) NOT NULL,
  amount_fen INT NOT NULL, points INT NOT NULL, store_id VARCHAR(40), store_name VARCHAR(100) NOT NULL,
  receiver VARCHAR(50) NOT NULL, phone VARCHAR(30) NOT NULL, address VARCHAR(240) NOT NULL,
  redeem_code VARCHAR(32) UNIQUE, operator_id VARCHAR(40), tracking VARCHAR(120) NOT NULL,
  created_at BIGINT NOT NULL, paid_at BIGINT, verified_at BIGINT, eligible_at BIGINT,
  payment_ref VARCHAR(100) UNIQUE, refund_no VARCHAR(40) UNIQUE,
  UNIQUE(member_id, request_key), INDEX idx_member_order(member_id,created_at),
  INDEX idx_order_time(created_at,id), INDEX idx_orders_status(status,created_at), INDEX idx_store_orders(store_id,status,created_at),
  FOREIGN KEY(member_id) REFERENCES mall_member(id), FOREIGN KEY(store_id) REFERENCES mall_store(id)
);
CREATE TABLE IF NOT EXISTS voucher_term (
 order_id VARCHAR(36) PRIMARY KEY,expires_at BIGINT NOT NULL,INDEX idx_voucher_expiry(expires_at,order_id),FOREIGN KEY(order_id) REFERENCES mall_order(id)
);
CREATE TABLE IF NOT EXISTS order_line (
  order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL, name VARCHAR(80) NOT NULL,
  spec VARCHAR(80) NOT NULL,image VARCHAR(512) NOT NULL, price_fen INT NOT NULL,points INT NOT NULL,
  quantity INT NOT NULL, cap_points BIGINT NOT NULL, PRIMARY KEY(order_id,item_id),
  FOREIGN KEY(order_id) REFERENCES mall_order(id), FOREIGN KEY(item_id) REFERENCES mall_item(id)
);
CREATE TABLE IF NOT EXISTS order_parcel (
  order_id VARCHAR(36) NOT NULL, merchant_id VARCHAR(40) NOT NULL, tracking VARCHAR(120) NOT NULL DEFAULT '',
  shipped_at BIGINT, PRIMARY KEY(order_id,merchant_id), INDEX idx_parcel_merchant(merchant_id,shipped_at,order_id),
  FOREIGN KEY(order_id) REFERENCES mall_order(id)
);
CREATE TABLE IF NOT EXISTS parcel_line (
  order_id VARCHAR(36) NOT NULL, item_id VARCHAR(40) NOT NULL, merchant_id VARCHAR(40) NOT NULL,
  PRIMARY KEY(order_id,item_id), FOREIGN KEY(order_id,item_id) REFERENCES order_line(order_id,item_id),
  FOREIGN KEY(order_id,merchant_id) REFERENCES order_parcel(order_id,merchant_id)
);
CREATE TABLE IF NOT EXISTS order_kit (
 order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL,contents VARCHAR(1200) NOT NULL,PRIMARY KEY(order_id,item_id),
 FOREIGN KEY(order_id,item_id) REFERENCES order_line(order_id,item_id)
);
CREATE TABLE IF NOT EXISTS point_entry (
  id VARCHAR(40) PRIMARY KEY, member_id VARCHAR(40) NOT NULL, change_points BIGINT NOT NULL,
  balance BIGINT NOT NULL, reason VARCHAR(120) NOT NULL, reference_id VARCHAR(72) NOT NULL,
  created_at BIGINT NOT NULL, UNIQUE(member_id,reference_id), INDEX idx_point_member(member_id,created_at),
  FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS sale_refund (
  id VARCHAR(36) PRIMARY KEY, order_id VARCHAR(36) NOT NULL, request_key VARCHAR(72) NOT NULL,
  amount_fen INT NOT NULL, original_status VARCHAR(24) NOT NULL, requested_at BIGINT NOT NULL, completed_at BIGINT,
  UNIQUE(order_id,request_key), INDEX idx_refund_order(order_id,completed_at), FOREIGN KEY(order_id) REFERENCES mall_order(id)
);
CREATE TABLE IF NOT EXISTS sale_refund_line (
  refund_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL,quantity INT NOT NULL,
  PRIMARY KEY(refund_id,item_id), FOREIGN KEY(refund_id) REFERENCES sale_refund(id)
);
CREATE TABLE IF NOT EXISTS returned_line (
  order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL,quantity INT NOT NULL,
  PRIMARY KEY(order_id,item_id),FOREIGN KEY(order_id,item_id) REFERENCES order_line(order_id,item_id)
);
CREATE TABLE IF NOT EXISTS stock_to_receive (
 order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL,units INT NOT NULL,received INT NOT NULL DEFAULT 0,
 PRIMARY KEY(order_id,item_id),FOREIGN KEY(order_id,item_id) REFERENCES order_line(order_id,item_id)
);
CREATE TABLE IF NOT EXISTS stock_receipt (
 order_id VARCHAR(36) NOT NULL,request_key VARCHAR(64) NOT NULL,item_id VARCHAR(40) NOT NULL,units INT NOT NULL,actor VARCHAR(80) NOT NULL,received_at BIGINT NOT NULL,
 PRIMARY KEY(order_id,request_key),FOREIGN KEY(order_id,item_id) REFERENCES stock_to_receive(order_id,item_id)
);
CREATE TABLE IF NOT EXISTS tier_version (
  tier_yuan INT NOT NULL,effective_at BIGINT NOT NULL,multiple INT NOT NULL,pool_level INT NOT NULL,actor VARCHAR(80) NOT NULL,
  PRIMARY KEY(tier_yuan,effective_at)
);
CREATE TABLE IF NOT EXISTS draft_pool (tier_yuan INT PRIMARY KEY,pool_level INT NOT NULL);
CREATE TABLE IF NOT EXISTS order_tier (
  order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL,pool_level INT NOT NULL,
  PRIMARY KEY(order_id,item_id),FOREIGN KEY(order_id,item_id) REFERENCES order_line(order_id,item_id)
);
CREATE TABLE IF NOT EXISTS member_referral (
  member_id VARCHAR(40) PRIMARY KEY, referrer_id VARCHAR(40) NOT NULL, linked_at BIGINT NOT NULL,
  INDEX idx_referral_parent(referrer_id), FOREIGN KEY(member_id) REFERENCES mall_member(id), FOREIGN KEY(referrer_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS referred_order (
  order_id VARCHAR(36) PRIMARY KEY, referrer_id VARCHAR(40) NOT NULL, INDEX idx_referred_order(referrer_id,order_id),
  FOREIGN KEY(order_id) REFERENCES mall_order(id), FOREIGN KEY(referrer_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS settlement_policy (
  effective_at BIGINT PRIMARY KEY, points_per_yuan DECIMAL(12,4) NOT NULL, actor VARCHAR(80) NOT NULL
);
CREATE TABLE IF NOT EXISTS settlement_backfill (
  first_due_at BIGINT PRIMARY KEY, before_due_at BIGINT NOT NULL, release_at BIGINT NOT NULL,
  FOREIGN KEY(first_due_at) REFERENCES settlement_policy(effective_at)
);
CREATE TABLE IF NOT EXISTS settlement_source (
  order_id VARCHAR(36) PRIMARY KEY, due_at BIGINT NOT NULL, INDEX idx_source_due(due_at,order_id),
  FOREIGN KEY(order_id) REFERENCES mall_order(id)
);
CREATE TABLE IF NOT EXISTS settlement_day (
  due_at BIGINT PRIMARY KEY, turnover_fen BIGINT NOT NULL, budget BIGINT NOT NULL,
  awarded BIGINT NOT NULL, posted_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS settlement_order (
 due_at BIGINT NOT NULL,order_id VARCHAR(36) NOT NULL,amount_fen INT NOT NULL,refund_fen INT NOT NULL,net_fen INT NOT NULL,status VARCHAR(24) NOT NULL,
 PRIMARY KEY(due_at,order_id),FOREIGN KEY(due_at) REFERENCES settlement_day(due_at),FOREIGN KEY(order_id) REFERENCES mall_order(id)
);
CREATE TABLE IF NOT EXISTS lot_award (
  order_id VARCHAR(36) NOT NULL, item_id VARCHAR(40) NOT NULL, awarded BIGINT NOT NULL,
  PRIMARY KEY(order_id,item_id), FOREIGN KEY(order_id,item_id) REFERENCES order_line(order_id,item_id)
);
CREATE TABLE IF NOT EXISTS income_entry (
  id VARCHAR(40) PRIMARY KEY, member_id VARCHAR(40) NOT NULL, kind VARCHAR(20) NOT NULL,
  gross BIGINT NOT NULL, redeemable BIGINT NOT NULL, channel_tenths BIGINT NOT NULL, reserved_tenths BIGINT NOT NULL,
  due_at BIGINT NOT NULL, posted_at BIGINT NOT NULL, reason VARCHAR(120) NOT NULL, reference_id VARCHAR(75) NOT NULL UNIQUE,
  INDEX idx_income_member(member_id,due_at), FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS sales_policy (
  effective_at BIGINT PRIMARY KEY, mode VARCHAR(12) NOT NULL, threshold_kind VARCHAR(20) NOT NULL,actor VARCHAR(80) NOT NULL
);
CREATE TABLE IF NOT EXISTS sales_result (
  due_at BIGINT NOT NULL,member_id VARCHAR(40) NOT NULL,units BIGINT NOT NULL,up_depth INT NOT NULL,down_depth INT NOT NULL,
  base_points BIGINT NOT NULL,carry_in INT NOT NULL,carry_out INT NOT NULL,awarded BIGINT NOT NULL,mode VARCHAR(12) NOT NULL,
  PRIMARY KEY(due_at,member_id),INDEX idx_sales_member(member_id,due_at),FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS sales_basis (
  due_at BIGINT NOT NULL,member_id VARCHAR(40) NOT NULL,source_id VARCHAR(40) NOT NULL,direction VARCHAR(8) NOT NULL,depth INT NOT NULL,base_points BIGINT NOT NULL,
  PRIMARY KEY(due_at,member_id,source_id),FOREIGN KEY(due_at,member_id) REFERENCES sales_result(due_at,member_id)
);
CREATE TABLE IF NOT EXISTS pool_allocation (
  due_at BIGINT NOT NULL,order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL,gross BIGINT NOT NULL,
  PRIMARY KEY(due_at,order_id,item_id),FOREIGN KEY(order_id,item_id) REFERENCES order_line(order_id,item_id)
);
CREATE TABLE IF NOT EXISTS income_approval (
  id VARCHAR(60) PRIMARY KEY, member_id VARCHAR(40) NOT NULL, kind VARCHAR(20) NOT NULL,
  points BIGINT NOT NULL, due_at BIGINT NOT NULL, reason VARCHAR(120) NOT NULL, actor VARCHAR(80) NOT NULL,
  posted BOOLEAN NOT NULL DEFAULT FALSE, INDEX idx_approval_due(posted,due_at),
  FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS sales_checked_approval (
  due_at BIGINT NOT NULL,member_id VARCHAR(40) NOT NULL,approval_id VARCHAR(60) NOT NULL UNIQUE,
  PRIMARY KEY(due_at,member_id),
  FOREIGN KEY(due_at,member_id) REFERENCES sales_result(due_at,member_id),
  FOREIGN KEY(approval_id) REFERENCES income_approval(id)
);
CREATE TABLE IF NOT EXISTS income_basis (
  approval_id VARCHAR(60) NOT NULL,order_id VARCHAR(36) NOT NULL,net_fen INT NOT NULL,
  PRIMARY KEY(approval_id,order_id),FOREIGN KEY(approval_id) REFERENCES income_approval(id),FOREIGN KEY(order_id) REFERENCES mall_order(id)
);
CREATE TABLE IF NOT EXISTS income_resolution (
 approval_id VARCHAR(60) NOT NULL,request_key VARCHAR(60) NOT NULL,state VARCHAR(12) NOT NULL,old_points BIGINT NOT NULL,new_points BIGINT NOT NULL,
 previous_due BIGINT NOT NULL,new_due BIGINT,old_basis TEXT NOT NULL,reason VARCHAR(80) NOT NULL,actor VARCHAR(80) NOT NULL,at_time BIGINT NOT NULL,
 PRIMARY KEY(approval_id,request_key),FOREIGN KEY(approval_id) REFERENCES income_approval(id)
);
CREATE TABLE IF NOT EXISTS income_hold (
  approval_id VARCHAR(60) PRIMARY KEY,reason VARCHAR(100) NOT NULL,FOREIGN KEY(approval_id) REFERENCES income_approval(id)
);
CREATE TABLE IF NOT EXISTS management_statement (
 id VARCHAR(60) PRIMARY KEY,member_id VARCHAR(40) NOT NULL,start_day DATE NOT NULL,end_day DATE NOT NULL,
 net_fen BIGINT NOT NULL,assessed_fen BIGINT NOT NULL,basis_fen BIGINT NOT NULL,rank_name VARCHAR(12) NOT NULL,
 rate INT NOT NULL,amount_fen BIGINT NOT NULL,points BIGINT NOT NULL,reason VARCHAR(80) NOT NULL,actor VARCHAR(80) NOT NULL,
 UNIQUE(member_id,start_day,end_day),FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS management_assessment (
 statement_id VARCHAR(60) PRIMARY KEY, assessed_fen BIGINT,
 FOREIGN KEY(statement_id) REFERENCES management_statement(id)
);
CREATE TABLE IF NOT EXISTS store_statement (
 id VARCHAR(60) PRIMARY KEY,store_id VARCHAR(40) NOT NULL,partner_id VARCHAR(40) NOT NULL,allowance_member VARCHAR(40),
 start_day DATE NOT NULL,end_day DATE NOT NULL,capital_fen BIGINT NOT NULL,revenue_fen BIGINT NOT NULL,cost_fen BIGINT NOT NULL,
 basis_fen BIGINT NOT NULL,company_fen BIGINT NOT NULL,partner_fen BIGINT NOT NULL,allowance_fen BIGINT NOT NULL,
 partner_points BIGINT NOT NULL,allowance_points BIGINT NOT NULL,due_at BIGINT NOT NULL,reason VARCHAR(80) NOT NULL,actor VARCHAR(80) NOT NULL,
 UNIQUE(store_id,start_day,end_day),INDEX idx_statement_partner(partner_id,due_at),INDEX idx_statement_allowance(allowance_member,due_at),
 FOREIGN KEY(store_id) REFERENCES mall_store(id),FOREIGN KEY(partner_id) REFERENCES mall_member(id),FOREIGN KEY(allowance_member) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS vehicle_benefit (
 id VARCHAR(60) PRIMARY KEY,member_id VARCHAR(40) NOT NULL,business_date DATE NOT NULL,model_name VARCHAR(80) NOT NULL,
 reason VARCHAR(80) NOT NULL,due_at BIGINT NOT NULL,delivered_at BIGINT,actor VARCHAR(80) NOT NULL,delivered_by VARCHAR(80),
 INDEX idx_vehicle_member(member_id,due_at),FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS point_correction (
  id VARCHAR(40) PRIMARY KEY,member_id VARCHAR(40) NOT NULL,reference_id VARCHAR(72) NOT NULL,
  reason VARCHAR(80) NOT NULL,proposer VARCHAR(40) NOT NULL,proposed_at BIGINT NOT NULL,
  reviewer VARCHAR(40),reviewed_at BIGINT,state VARCHAR(12) NOT NULL,
  UNIQUE(member_id,reference_id),INDEX idx_review(state,proposed_at),
  FOREIGN KEY(member_id,reference_id) REFERENCES point_entry(member_id,reference_id)
);
CREATE TABLE IF NOT EXISTS order_event (
  id VARCHAR(36) PRIMARY KEY, order_id VARCHAR(36) NOT NULL, status VARCHAR(24) NOT NULL,
  actor VARCHAR(80) NOT NULL, occurred_at BIGINT NOT NULL, INDEX idx_event_order(order_id,occurred_at),
  FOREIGN KEY(order_id) REFERENCES mall_order(id)
);

CREATE TABLE IF NOT EXISTS staff_profile (
 id VARCHAR(40) PRIMARY KEY, partner_id VARCHAR(40), disabled BOOLEAN NOT NULL DEFAULT FALSE,
 contact VARCHAR(80) NOT NULL DEFAULT '', return_address VARCHAR(240) NOT NULL DEFAULT '',
 FOREIGN KEY(id) REFERENCES mall_staff(id), FOREIGN KEY(partner_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS return_tracking (
 order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL,tracking VARCHAR(120) NOT NULL,
 PRIMARY KEY(order_id,item_id),FOREIGN KEY(order_id,item_id) REFERENCES stock_to_receive(order_id,item_id)
);
