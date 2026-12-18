-- E08：MySQL 索引与深分页实验（MySQL 8.0）
DROP TABLE IF EXISTS e08_order;
CREATE TABLE e08_order (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  status TINYINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  payload VARCHAR(200) NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB;

-- 初始故意不建 user_id 索引，观察全表扫描
-- CREATE INDEX idx_user_created ON e08_order(user_id, created_at);

-- E08 深分页（优化前）
-- SELECT id, payload FROM e08_order ORDER BY id LIMIT 100000, 20;
-- E08 深分页（游标分页优化后）
-- SELECT id, payload FROM e08_order WHERE id > :lastId ORDER BY id LIMIT 20;
-- E08 非兼容变更示例：增加索引（属于 DDL）
-- CREATE INDEX idx_user_created ON e08_order(user_id, created_at);
-- E08 覆盖索引示例
-- SELECT id, user_id FROM e08_order WHERE user_id = 42;
-- UPDATE ... JOIN 用于批量回填；实际脚本由运行器执行