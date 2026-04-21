-- Index optimization for the current v2/v3 SQL patterns.
-- Goal:
-- 1. Keep correctness indexes: primary keys and unique keys.
-- 2. Keep only indexes that serve the current core query paths.
-- 3. Reduce write amplification on hot tables.
-- 4. Replace single-column time indexes with composite indexes that match
--    the warmup / expiration scan order.

-- product: joins use the primary key only.
ALTER TABLE `product`
    DROP INDEX `idx_product_name`,
    DROP INDEX `idx_product_status`;

-- seckill_activity: joins use the primary key only.
ALTER TABLE `seckill_activity`
    DROP INDEX `idx_activity_name`,
    DROP INDEX `idx_activity_status`,
    DROP INDEX `idx_activity_time`;

-- seckill_goods:
-- 1. Keep uk_activity_product for configuration uniqueness.
-- 2. Replace scattered time indexes with (time, id) composite indexes to
--    better match the current range scan + order by pattern.
ALTER TABLE `seckill_goods`
    DROP INDEX `idx_product_id`,
    DROP INDEX `idx_goods_start_time`,
    DROP INDEX `idx_goods_end_time`,
    DROP INDEX `idx_goods_status_time`,
    DROP INDEX `idx_activity_id`,
    ADD INDEX `idx_goods_start_time_id` (`start_time`, `id`),
    ADD INDEX `idx_goods_end_time_id` (`end_time`, `id`);

-- seckill_order: current application SQL reads by primary key and order_no.
ALTER TABLE `seckill_order`
    DROP INDEX `idx_user_id`,
    DROP INDEX `idx_seckill_goods_id`,
    DROP INDEX `idx_activity_id`,
    DROP INDEX `idx_order_status`,
    DROP INDEX `idx_user_goods`;

-- user_seckill_record:
-- keep uk_user_goods because it both enforces and serves "one user, one goods".
ALTER TABLE `user_seckill_record`
    DROP INDEX `idx_activity_id`,
    DROP INDEX `idx_user_client_request_id`,
    DROP INDEX `idx_order_id`,
    DROP INDEX `idx_record_status`;

-- stock_log:
-- keep order_no / biz_no for direct tracing,
-- and make the goods dimension friendlier for chronological audits.
ALTER TABLE `stock_log`
    DROP INDEX `idx_seckill_goods_id`,
    DROP INDEX `idx_change_type`,
    ADD INDEX `idx_goods_time` (`seckill_goods_id`, `create_time`);
