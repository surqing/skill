-- schema-mysql.sql
-- 本地学习版：配合 spring.sql.init.mode=always 使用
-- 每次 Spring Boot 启动时都会执行
-- 这里采用“先删后建”的方式，保证重复启动不报错
-- 注意：这会清空本地数据，只建议 local 开发环境使用

DROP TABLE IF EXISTS `stock_log`;
DROP TABLE IF EXISTS `user_seckill_record`;
DROP TABLE IF EXISTS `seckill_order`;
DROP TABLE IF EXISTS `seckill_goods`;
DROP TABLE IF EXISTS `seckill_activity`;
DROP TABLE IF EXISTS `product`;

CREATE TABLE `product` (
                           `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '商品主键ID',
                           `product_name` varchar(128) NOT NULL COMMENT '商品名称',
                           `product_title` varchar(255) DEFAULT NULL COMMENT '商品副标题/卖点',
                           `original_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '商品原价',
                           `product_status` tinyint NOT NULL DEFAULT 1 COMMENT '商品状态：1-上架，2-下架',
                           `cover_image` varchar(512) DEFAULT NULL COMMENT '商品封面图地址',
                           `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                           `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                           PRIMARY KEY (`id`),
                           KEY `idx_product_name` (`product_name`),
                           KEY `idx_product_status` (`product_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品基础信息表';

CREATE TABLE `seckill_activity` (
                                    `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '活动主键ID',
                                    `activity_name` varchar(128) NOT NULL COMMENT '活动名称',
                                    `activity_desc` varchar(512) DEFAULT NULL COMMENT '活动描述',
                                    `start_time` datetime NOT NULL COMMENT '活动开始时间',
                                    `end_time` datetime NOT NULL COMMENT '活动结束时间',
                                    `activity_status` tinyint NOT NULL DEFAULT 1 COMMENT '活动状态：1-待开始，2-进行中，3-已结束，4-下线',
                                    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                                    PRIMARY KEY (`id`),
                                    KEY `idx_activity_name` (`activity_name`),
                                    KEY `idx_activity_status` (`activity_status`),
                                    KEY `idx_activity_time` (`start_time`, `end_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀活动表';

CREATE TABLE `seckill_goods` (
                                 `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '秒杀商品主键ID',
                                 `activity_id` bigint unsigned NOT NULL COMMENT '秒杀活动ID',
                                 `product_id` bigint unsigned NOT NULL COMMENT '商品ID',
                                 `seckill_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '秒杀价格',
                                 `seckill_stock` int unsigned NOT NULL DEFAULT 0 COMMENT '秒杀总库存',
                                 `available_stock` int unsigned NOT NULL DEFAULT 0 COMMENT '当前可用库存',
                                 `limit_per_user` int unsigned NOT NULL DEFAULT 1 COMMENT '单用户限购数量',
                                 `goods_status` tinyint NOT NULL DEFAULT 1 COMMENT '状态：1-待开始，2-进行中，3-已结束，4-下线',
                                 `version` int unsigned NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
                                 `start_time` datetime NOT NULL COMMENT '秒杀开始时间',
                                 `end_time` datetime NOT NULL COMMENT '秒杀结束时间',
                                 `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                 `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                                 PRIMARY KEY (`id`),
                                 UNIQUE KEY `uk_activity_product` (`activity_id`, `product_id`),
                                 KEY `idx_product_id` (`product_id`),
                                 KEY `idx_goods_status_time` (`goods_status`, `start_time`, `end_time`),
                                 KEY `idx_activity_id` (`activity_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀商品表';

CREATE TABLE `seckill_order` (
                                 `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '订单主键ID',
                                 `order_no` varchar(64) NOT NULL COMMENT '业务订单号',
                                 `user_id` bigint unsigned NOT NULL COMMENT '用户ID',
                                 `activity_id` bigint unsigned NOT NULL COMMENT '秒杀活动ID',
                                 `seckill_goods_id` bigint unsigned NOT NULL COMMENT '秒杀商品ID',
                                 `product_id` bigint unsigned NOT NULL COMMENT '商品ID',
                                 `purchase_quantity` int unsigned NOT NULL DEFAULT 1 COMMENT '购买数量',
                                 `unit_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '下单单价',
                                 `total_amount` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '订单总金额',
                                 `order_status` tinyint NOT NULL DEFAULT 1 COMMENT '订单状态：1-待支付，2-已支付，3-已取消，4-已超时关闭',
                                 `remark` varchar(255) DEFAULT NULL COMMENT '备注',
                                 `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                 `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                                 PRIMARY KEY (`id`),
                                 UNIQUE KEY `uk_order_no` (`order_no`),
                                 KEY `idx_user_id` (`user_id`),
                                 KEY `idx_seckill_goods_id` (`seckill_goods_id`),
                                 KEY `idx_activity_id` (`activity_id`),
                                 KEY `idx_order_status` (`order_status`),
                                 KEY `idx_user_goods` (`user_id`, `seckill_goods_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀订单表';

CREATE TABLE `user_seckill_record` (
                                       `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键ID',
                                       `user_id` bigint unsigned NOT NULL COMMENT '用户ID',
                                       `activity_id` bigint unsigned NOT NULL COMMENT '活动ID',
                                       `seckill_goods_id` bigint unsigned NOT NULL COMMENT '秒杀商品ID',
                                       `client_request_id` varchar(64) NOT NULL COMMENT '客户端请求幂等号',
                                       `order_id` bigint unsigned DEFAULT NULL COMMENT '关联订单ID',
                                       `record_status` tinyint NOT NULL DEFAULT 1 COMMENT '状态：1-占位中，2-已下单，3-已取消，4-已释放',
                                       `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                       `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                                       PRIMARY KEY (`id`),
                                       UNIQUE KEY `uk_user_goods` (`user_id`, `seckill_goods_id`),
                                       KEY `idx_activity_id` (`activity_id`),
                                       KEY `idx_user_client_request_id` (`user_id`, `client_request_id`),
                                       KEY `idx_order_id` (`order_id`),
                                       KEY `idx_record_status` (`record_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户秒杀记录表';

CREATE TABLE `stock_log` (
                             `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键ID',
                             `seckill_goods_id` bigint unsigned NOT NULL COMMENT '秒杀商品ID',
                             `order_no` varchar(64) DEFAULT NULL COMMENT '关联订单号',
                             `change_type` tinyint NOT NULL COMMENT '变更类型：1-初始化，2-扣减，3-回补，4-补偿',
                             `change_count` int NOT NULL COMMENT '变更数量',
                             `before_stock` int unsigned NOT NULL COMMENT '变更前库存',
                             `after_stock` int unsigned NOT NULL COMMENT '变更后库存',
                             `biz_no` varchar(64) DEFAULT NULL COMMENT '业务流水号',
                             `remark` varchar(255) DEFAULT NULL COMMENT '备注',
                             `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                             PRIMARY KEY (`id`),
                             KEY `idx_seckill_goods_id` (`seckill_goods_id`),
                             KEY `idx_order_no` (`order_no`),
                             KEY `idx_change_type` (`change_type`),
                             KEY `idx_biz_no` (`biz_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存流水表';
