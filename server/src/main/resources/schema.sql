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
CREATE TABLE IF NOT EXISTS order_line (
  order_id VARCHAR(36) NOT NULL,item_id VARCHAR(40) NOT NULL, name VARCHAR(80) NOT NULL,
  spec VARCHAR(80) NOT NULL,image VARCHAR(512) NOT NULL, price_fen INT NOT NULL,points INT NOT NULL,
  quantity INT NOT NULL, cap_points BIGINT NOT NULL, PRIMARY KEY(order_id,item_id),
  FOREIGN KEY(order_id) REFERENCES mall_order(id), FOREIGN KEY(item_id) REFERENCES mall_item(id)
);
CREATE TABLE IF NOT EXISTS point_entry (
  id VARCHAR(40) PRIMARY KEY, member_id VARCHAR(40) NOT NULL, change_points BIGINT NOT NULL,
  balance BIGINT NOT NULL, reason VARCHAR(120) NOT NULL, reference_id VARCHAR(72) NOT NULL,
  created_at BIGINT NOT NULL, UNIQUE(member_id,reference_id), INDEX idx_point_member(member_id,created_at),
  FOREIGN KEY(member_id) REFERENCES mall_member(id)
);
CREATE TABLE IF NOT EXISTS order_event (
  id VARCHAR(36) PRIMARY KEY, order_id VARCHAR(36) NOT NULL, status VARCHAR(24) NOT NULL,
  actor VARCHAR(80) NOT NULL, occurred_at BIGINT NOT NULL, INDEX idx_event_order(order_id,occurred_at),
  FOREIGN KEY(order_id) REFERENCES mall_order(id)
);
