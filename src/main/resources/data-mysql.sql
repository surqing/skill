-- data-mysql.sql
-- 本地学习版初始化数据
-- 这里不初始化订单和用户抢购记录，因为它们应该由业务流程自然产生

INSERT INTO `product`
(`id`, `product_name`, `product_title`, `original_price`, `product_status`, `cover_image`)
VALUES
    (1001, 'Apple iPhone 16', 'A18 芯片，适合秒杀演示', 6999.00, 1, 'https://example.com/iphone16.jpg'),
    (1002, 'Xiaomi Pad 7', '高性价比平板', 2499.00, 1, 'https://example.com/pad7.jpg');

INSERT INTO `seckill_activity`
(`id`, `activity_name`, `activity_desc`, `start_time`, `end_time`, `activity_status`)
VALUES
    (
        2001,
        '本地秒杀演示专场',
        '启动应用后默认处于进行中，方便直接联调和测试',
        DATE_SUB(NOW(), INTERVAL 10 MINUTE),
        DATE_ADD(NOW(), INTERVAL 2 HOUR),
        2
    );

INSERT INTO `seckill_goods`
(
    `id`, `activity_id`, `product_id`, `seckill_price`, `seckill_stock`, `available_stock`,
    `limit_per_user`, `goods_status`, `version`, `start_time`, `end_time`
)
VALUES
    (
        3001, 2001, 1001,
        4999.00, 1000, 1000,
        1, 2, 0,
        DATE_SUB(NOW(), INTERVAL 10 MINUTE),
        DATE_ADD(NOW(), INTERVAL 2 HOUR)
    ),
    (
        3002, 2001, 1002,
        1799.00, 50, 50,
        1, 2, 0,
        DATE_SUB(NOW(), INTERVAL 10 MINUTE),
        DATE_ADD(NOW(), INTERVAL 2 HOUR)
    );

INSERT INTO `stock_log`
(`seckill_goods_id`, `order_no`, `change_type`, `change_count`, `before_stock`, `after_stock`, `biz_no`, `remark`)
VALUES
    (3001, NULL, 1, 100, 0, 100, 'INIT-3001', '初始化库存'),
    (3002, NULL, 1, 50, 0, 50, 'INIT-3002', '初始化库存');