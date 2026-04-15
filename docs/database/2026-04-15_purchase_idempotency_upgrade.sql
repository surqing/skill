-- Upgrade notes:
-- 1. Use this when user_seckill_record already exists with historical data.
-- 2. This upgrades purchase idempotency to persist clientRequestId.

ALTER TABLE `user_seckill_record`
    ADD COLUMN `client_request_id` varchar(64) NULL COMMENT '客户端请求幂等号' AFTER `seckill_goods_id`;

UPDATE `user_seckill_record`
SET `client_request_id` = CONCAT('LEGACY-', `id`)
WHERE `client_request_id` IS NULL;

ALTER TABLE `user_seckill_record`
    MODIFY COLUMN `client_request_id` varchar(64) NOT NULL COMMENT '客户端请求幂等号';

ALTER TABLE `user_seckill_record`
    ADD KEY `idx_user_client_request_id` (`user_id`, `client_request_id`);
