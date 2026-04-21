package top.surqing.seckill.service.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import top.surqing.seckill.common.BizException;
import top.surqing.seckill.common.ResultCode;
import top.surqing.seckill.domain.SeckillOrderDO;
import top.surqing.seckill.domain.UserSeckillRecordDO;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.mapper.SeckillOrderMapper;
import top.surqing.seckill.mapper.UserSeckillRecordMapper;
import top.surqing.seckill.mq.SeckillOrderCreateMessage;
import top.surqing.seckill.mq.V3MessageSendException;
import top.surqing.seckill.mq.V3RabbitPublisher;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;
import top.surqing.seckill.vo.SeckillPurchaseResultVO;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class RedisMqSeckillPurchaseService {

    private static final Logger log = LoggerFactory.getLogger(RedisMqSeckillPurchaseService.class);

    private static final int ACTIVITY_STATUS_ENABLED = 2;
    private static final int PRODUCT_STATUS_ONLINE = 1;
    private static final String KEY_PREFIX = "seckill:v3:goods:";
    private static final String ALL_KEYS_PATTERN = KEY_PREFIX + "*";
    private static final String VALID_IDS_KEY = KEY_PREFIX + "valid-ids";
    private static final String VALID_IDS_LOADED_KEY = KEY_PREFIX + "valid-ids:loaded";
    private static final String VALID_IDS_LOAD_LOCK_KEY = KEY_PREFIX + "valid-ids:load-lock";
    private static final String VALID_IDS_SENTINEL = "__loaded__";
    private static final String OK = "OK";
    private static final String PENDING = "PENDING";
    private static final String SUCCESS = "SUCCESS";
    private static final String FAILED = "FAILED";
    private static final String REPEAT_PURCHASE = "REPEAT_PURCHASE";
    private static final String CACHE_MISSING = "CACHE_MISSING";
    private static final Duration EMPTY_GOODS_TTL = Duration.ofSeconds(30);
    private static final Duration LOAD_LOCK_TTL = Duration.ofSeconds(3);
    private static final Duration LOAD_LOCK_WAIT = Duration.ofMillis(50);
    private static final Duration VALID_IDS_TTL = Duration.ofMinutes(5);
    private static final Duration VALID_IDS_EMPTY_TTL = Duration.ofSeconds(30);
    private static final Duration VALID_IDS_LOAD_LOCK_TTL = Duration.ofSeconds(5);
    private static final Duration MIN_USER_STATE_TTL = Duration.ofHours(24);
    private static final Duration WARMUP_LOCK_TTL = Duration.ofSeconds(30);

    private static final DefaultRedisScript<String> PURCHASE_SCRIPT = new DefaultRedisScript<>("""
            local infoKey = KEYS[1]
            local stockKey = KEYS[2]
            local userKey = KEYS[3]
            local nowMillis = tonumber(ARGV[1])
            local clientRequestId = ARGV[2]
            local quantity = tonumber(ARGV[3])
            local ttlSeconds = tonumber(ARGV[4])
            local messageId = ARGV[5]
            local orderNo = ARGV[6]

            if redis.call('EXISTS', infoKey) == 0 then return 'CACHE_MISSING' end
            if redis.call('HGET', infoKey, 'empty') == '1' then return 'GOODS_NOT_FOUND' end
            if quantity == nil or quantity <= 0 or quantity ~= 1 then return 'UNSUPPORTED_PURCHASE_QUANTITY' end

            local activityStatus = tonumber(redis.call('HGET', infoKey, 'activityStatus'))
            local productStatus = tonumber(redis.call('HGET', infoKey, 'productStatus'))
            local startMillis = tonumber(redis.call('HGET', infoKey, 'startMillis'))
            local endMillis = tonumber(redis.call('HGET', infoKey, 'endMillis'))
            local limitPerUser = tonumber(redis.call('HGET', infoKey, 'limitPerUser'))
            if activityStatus == nil or productStatus == nil
                or startMillis == nil or endMillis == nil or limitPerUser == nil then
                return 'TIME_CONFIG_INVALID'
            end

            if activityStatus ~= 2 then return 'ACTIVITY_UNAVAILABLE' end
            if productStatus ~= 1 then return 'PRODUCT_OFFLINE' end
            if nowMillis < startMillis then return 'ACTIVITY_NOT_STARTED' end
            if nowMillis > endMillis then return 'ACTIVITY_ENDED' end
            if quantity > limitPerUser then return 'EXCEED_LIMIT_PER_USER' end

            if redis.call('EXISTS', userKey) == 1 then
                local cachedClientRequestId = redis.call('HGET', userKey, 'clientRequestId')
                if cachedClientRequestId ~= clientRequestId then return 'REPEAT_PURCHASE' end
                local status = redis.call('HGET', userKey, 'status')
                if status == 'SUCCESS' then
                    return 'SUCCESS|' .. (redis.call('HGET', userKey, 'orderId') or '') .. '|'
                        .. (redis.call('HGET', userKey, 'orderNo') or '') .. '|'
                        .. (redis.call('HGET', userKey, 'orderStatus') or '')
                end
                if status == 'FAILED' then
                    return 'FAILED|' .. (redis.call('HGET', userKey, 'failureCode') or '') .. '|'
                        .. (redis.call('HGET', userKey, 'failureMessage') or '')
                end
                return 'PENDING'
            end

            local stock = tonumber(redis.call('GET', stockKey))
            if stock == nil then return 'CACHE_MISSING' end
            if stock < quantity then return 'STOCK_NOT_ENOUGH' end
            local remainingStock = redis.call('DECRBY', stockKey, quantity)
            redis.call('HSET', userKey, 'status', 'PENDING', 'clientRequestId', clientRequestId,
                'messageId', messageId, 'orderNo', orderNo)
            redis.call('EXPIRE', userKey, ttlSeconds)
            return 'OK|' .. remainingStock
            """, String.class);

    private static final DefaultRedisScript<Long> RELEASE_LOAD_LOCK_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

    private static final DefaultRedisScript<Long> RELEASE_RESERVATION_SCRIPT = new DefaultRedisScript<>("""
            local stockKey = KEYS[1]
            local userKey = KEYS[2]
            local clientRequestId = ARGV[1]
            local quantity = tonumber(ARGV[2])
            if redis.call('HGET', userKey, 'status') == 'PENDING'
                and redis.call('HGET', userKey, 'clientRequestId') == clientRequestId then
                redis.call('DEL', userKey)
                redis.call('INCRBY', stockKey, quantity)
                return 1
            end
            return 0
            """, Long.class);

    private static final DefaultRedisScript<Long> MARK_SUCCESS_SCRIPT = new DefaultRedisScript<>("""
            local userKey = KEYS[1]
            local clientRequestId = ARGV[1]
            local cachedClientRequestId = redis.call('HGET', userKey, 'clientRequestId')
            if cachedClientRequestId ~= false and cachedClientRequestId ~= clientRequestId then return 0 end
            redis.call('HSET', userKey, 'status', 'SUCCESS', 'clientRequestId', clientRequestId,
                'orderId', ARGV[2], 'orderNo', ARGV[3], 'orderStatus', ARGV[4])
            redis.call('EXPIRE', userKey, tonumber(ARGV[5]))
            return 1
            """, Long.class);

    private static final DefaultRedisScript<Long> MARK_FAILED_AND_RELEASE_SCRIPT = new DefaultRedisScript<>("""
            local stockKey = KEYS[1]
            local userKey = KEYS[2]
            local clientRequestId = ARGV[1]
            local cachedClientRequestId = redis.call('HGET', userKey, 'clientRequestId')
            if cachedClientRequestId ~= false and cachedClientRequestId ~= clientRequestId then return 0 end
            local status = redis.call('HGET', userKey, 'status')
            if status == 'SUCCESS' then return 0 end
            if status == 'PENDING' then redis.call('INCRBY', stockKey, tonumber(ARGV[2])) end
            redis.call('HSET', userKey, 'status', 'FAILED', 'clientRequestId', clientRequestId,
                'failureCode', ARGV[3], 'failureMessage', ARGV[4])
            redis.call('EXPIRE', userKey, tonumber(ARGV[5]))
            return 1
            """, Long.class);

    private static final DefaultRedisScript<Long> MARK_FAILED_STOCK_EMPTY_SCRIPT = new DefaultRedisScript<>("""
            local stockKey = KEYS[1]
            local userKey = KEYS[2]
            local clientRequestId = ARGV[1]
            local cachedClientRequestId = redis.call('HGET', userKey, 'clientRequestId')
            if cachedClientRequestId ~= false and cachedClientRequestId ~= clientRequestId then return 0 end
            if redis.call('HGET', userKey, 'status') == 'SUCCESS' then return 0 end
            redis.call('SET', stockKey, '0', 'EX', tonumber(ARGV[4]))
            redis.call('HSET', userKey, 'status', 'FAILED', 'clientRequestId', clientRequestId,
                'failureCode', ARGV[2], 'failureMessage', ARGV[3])
            redis.call('EXPIRE', userKey, tonumber(ARGV[4]))
            return 1
            """, Long.class);

    private final SeckillGoodsMapper seckillGoodsMapper;
    private final UserSeckillRecordMapper userSeckillRecordMapper;
    private final SeckillOrderMapper seckillOrderMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final V3RabbitPublisher v3RabbitPublisher;

    public RedisMqSeckillPurchaseService(SeckillGoodsMapper seckillGoodsMapper,
                                         UserSeckillRecordMapper userSeckillRecordMapper,
                                         SeckillOrderMapper seckillOrderMapper,
                                         StringRedisTemplate stringRedisTemplate,
                                         V3RabbitPublisher v3RabbitPublisher) {
        this.seckillGoodsMapper = seckillGoodsMapper;
        this.userSeckillRecordMapper = userSeckillRecordMapper;
        this.seckillOrderMapper = seckillOrderMapper;
        this.stringRedisTemplate = stringRedisTemplate;
        this.v3RabbitPublisher = v3RabbitPublisher;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void clearV3CacheOnStartup() {
        try {
            Set<String> keys = stringRedisTemplate.keys(ALL_KEYS_PATTERN);
            if (keys != null && !keys.isEmpty()) {
                stringRedisTemplate.delete(keys);
                log.info("Cleared {} v3 seckill Redis keys on startup", keys.size());
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to clear v3 seckill Redis keys on startup", ex);
        }
    }

    public SeckillGoodsDetailVO warmUp(Long id) {
        validateGoodsId(id);
        SeckillGoodsDetailVO goodsDetailVO = seckillGoodsMapper.selectDetailById(id);
        if (goodsDetailVO == null) {
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }

        cacheGoods(goodsDetailVO);
        return goodsDetailVO;
    }

    public boolean tryWarmUp(Long id) {
        validateGoodsId(id);
        String lockKey = buildWarmupLockKey(id);
        String lockValue = UUID.randomUUID().toString();
        if (!tryAcquireGenericLock(lockKey, lockValue, WARMUP_LOCK_TTL)) {
            return false;
        }

        try {
            warmUp(id);
            return true;
        } finally {
            releaseLoadLock(lockKey, lockValue);
        }
    }

    public void evictGoodsCache(Long id) {
        validateGoodsId(id);
        deleteGoodsCache(id);
    }

    public SeckillGoodsDetailVO getDetailById(Long id) {
        validateGoodsId(id);
        SeckillGoodsDetailVO goodsDetailVO = seckillGoodsMapper.selectDetailById(id);
        if (goodsDetailVO == null) {
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }

        applyV3Availability(goodsDetailVO);
        return goodsDetailVO;
    }

    public SeckillPurchaseResultVO purchase(Long id, SeckillPurchaseRequestDTO requestDTO) {
        validateGoodsId(id);
        validatePurchaseRequest(requestDTO);
        ensureValidGoodsId(id); // 防止缓存穿透

        CachedGoods cachedGoods = getCachedGoods(id);
        String messageId = UUID.randomUUID().toString(); // 构建 消息唯一 ID
        String orderNo = generateOrderNo();
        PreDeductResult preDeductResult = preDeductInRedis(cachedGoods, requestDTO, messageId, orderNo);
        if (CACHE_MISSING.equals(preDeductResult.status())) {
            cachedGoods = reloadCachedGoodsFromDb(id);
            preDeductResult = preDeductInRedis(cachedGoods, requestDTO, messageId, orderNo);
        }

        if (SUCCESS.equals(preDeductResult.status())) {
            return buildSuccessResult(id, requestDTO, preDeductResult.orderId(), preDeductResult.orderNo(), preDeductResult.orderStatus());
        }
        if (PENDING.equals(preDeductResult.status())) {
            return buildPendingResult(id, requestDTO);
        }
        if (FAILED.equals(preDeductResult.status())) {
            return buildFailedResult(id, requestDTO, preDeductResult.failureCode(), preDeductResult.failureMessage());
        }
        if (!OK.equals(preDeductResult.status())) {
            throw toBizException(preDeductResult.status());
        }

        SeckillOrderCreateMessage message = buildMessage(cachedGoods, requestDTO, messageId, orderNo, preDeductResult.remainingStock());
        try {
            v3RabbitPublisher.sendOrderCreate(message);
        } catch (V3MessageSendException ex) {
            log.error("Failed to publish v3 order message, will release Redis reservation: messageId={}, goodsId={}, userId={}, clientRequestId={}",
                    messageId,
                    id,
                    requestDTO.getUserId(),
                    requestDTO.getClientRequestId(),
                    ex);
            releaseRedisReservation(cachedGoods.seckillGoodsId(), requestDTO.getUserId(), requestDTO.getClientRequestId(), requestDTO.getPurchaseQuantity());
            throw new BizException(ResultCode.MQ_SEND_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        return buildPendingResult(id, requestDTO);
    }

    public SeckillPurchaseResultVO getPurchaseResult(Long seckillGoodsId, Long userId, String clientRequestId) {
        validateGoodsId(seckillGoodsId);
        if (userId == null || userId <= 0 || clientRequestId == null || clientRequestId.isBlank()) {
            throw new BizException(ResultCode.INVALID_PARAM, HttpStatus.BAD_REQUEST);
        }

        PurchaseState state = readPurchaseState(seckillGoodsId, userId);
        if (state != null) {
            if (!clientRequestId.equals(state.clientRequestId())) {
                throw new BizException(ResultCode.REPEAT_PURCHASE, HttpStatus.OK);
            }
            return switch (state.status()) {
                case PENDING -> buildPendingResult(seckillGoodsId, userId, clientRequestId);
                case SUCCESS -> buildSuccessResult(seckillGoodsId, userId, clientRequestId, state.orderId(), state.orderNo(), state.orderStatus());
                case FAILED -> buildFailedResult(seckillGoodsId, userId, clientRequestId, state.failureCode(), state.failureMessage());
                default -> throw new BizException(ResultCode.USER_RECORD_STATUS_INVALID, HttpStatus.INTERNAL_SERVER_ERROR);
            };
        }

        UserSeckillRecordDO existingRecord = userSeckillRecordMapper.selectByUserAndGoods(userId, seckillGoodsId);
        if (existingRecord == null || existingRecord.getId() == null) {
            throw new BizException(ResultCode.PURCHASE_REQUEST_NOT_FOUND, HttpStatus.NOT_FOUND);
        }
        if (!clientRequestId.equals(existingRecord.getClientRequestId())) {
            throw new BizException(ResultCode.REPEAT_PURCHASE, HttpStatus.OK);
        }
        if (Integer.valueOf(1).equals(existingRecord.getRecordStatus())) {
            return buildPendingResult(seckillGoodsId, userId, clientRequestId);
        }
        if (Integer.valueOf(2).equals(existingRecord.getRecordStatus()) && existingRecord.getOrderId() != null) {
            SeckillOrderDO orderDO = seckillOrderMapper.selectById(existingRecord.getOrderId());
            if (orderDO == null || orderDO.getId() == null) {
                throw new BizException(ResultCode.USER_RECORD_STATUS_INVALID, HttpStatus.INTERNAL_SERVER_ERROR);
            }
            return buildSuccessResult(seckillGoodsId, userId, clientRequestId, orderDO.getId(), orderDO.getOrderNo(), orderDO.getOrderStatus());
        }

        return buildFailedResult(seckillGoodsId, userId, clientRequestId, ResultCode.PURCHASE_FAILED.getCode(), ResultCode.PURCHASE_FAILED.getMessage());
    }

    public PurchaseState readPurchaseState(Long seckillGoodsId, Long userId) {
        Map<Object, Object> values;
        try {
            values = stringRedisTemplate.opsForHash().entries(buildUserKey(seckillGoodsId, userId));
        } catch (RuntimeException ex) {
            log.error("Failed to read v3 Redis purchase state: goodsId={}, userId={}", seckillGoodsId, userId, ex);
            throw ex;
        }
        if (values.isEmpty()) {
            return null;
        }
        return new PurchaseState(
                stringValue(values.get("status")),
                stringValue(values.get("clientRequestId")),
                longValue(values.get("orderId")),
                stringValue(values.get("orderNo")),
                intValue(values.get("orderStatus")),
                intValue(values.get("failureCode")),
                stringValue(values.get("failureMessage")));
    }

    public void markRedisPurchaseSuccess(SeckillOrderCreateMessage message, SeckillOrderDO orderDO) {
        try {
            stringRedisTemplate.execute(
                    MARK_SUCCESS_SCRIPT,
                    List.of(buildUserKey(message.getSeckillGoodsId(), message.getUserId())),
                    message.getClientRequestId(),
                    String.valueOf(orderDO.getId()),
                    orderDO.getOrderNo(),
                    String.valueOf(orderDO.getOrderStatus()),
                    String.valueOf(userStateTtlSeconds()));
        } catch (RuntimeException ex) {
            log.error("Failed to mark v3 Redis purchase success: messageId={}, goodsId={}, userId={}",
                    message.getMessageId(), message.getSeckillGoodsId(), message.getUserId(), ex);
            throw ex;
        }
    }

    public void markRedisPurchaseFailedAndRelease(SeckillOrderCreateMessage message, ResultCode resultCode) {
        try {
            stringRedisTemplate.execute(
                    MARK_FAILED_AND_RELEASE_SCRIPT,
                    List.of(buildStockKey(message.getSeckillGoodsId()), buildUserKey(message.getSeckillGoodsId(), message.getUserId())),
                    message.getClientRequestId(),
                    String.valueOf(message.getPurchaseQuantity()),
                    String.valueOf(resultCode.getCode()),
                    resultCode.getMessage(),
                    String.valueOf(userStateTtlSeconds()));
        } catch (RuntimeException ex) {
            log.error("Failed to mark v3 Redis purchase failed and release stock: messageId={}, goodsId={}, userId={}",
                    message.getMessageId(), message.getSeckillGoodsId(), message.getUserId(), ex);
            throw ex;
        }
    }

    public void markRedisPurchaseFailedStockEmpty(SeckillOrderCreateMessage message, ResultCode resultCode) {
        try {
            stringRedisTemplate.execute(
                    MARK_FAILED_STOCK_EMPTY_SCRIPT,
                    List.of(buildStockKey(message.getSeckillGoodsId()), buildUserKey(message.getSeckillGoodsId(), message.getUserId())),
                    message.getClientRequestId(),
                    String.valueOf(resultCode.getCode()),
                    resultCode.getMessage(),
                    String.valueOf(userStateTtlSeconds()));
        } catch (RuntimeException ex) {
            log.error("Failed to mark v3 Redis purchase stock empty: messageId={}, goodsId={}, userId={}",
                    message.getMessageId(), message.getSeckillGoodsId(), message.getUserId(), ex);
            throw ex;
        }
    }

    public void releaseRedisReservation(SeckillOrderCreateMessage message) {
        releaseRedisReservation(message.getSeckillGoodsId(), message.getUserId(), message.getClientRequestId(), message.getPurchaseQuantity());
    }

    private void releaseRedisReservation(Long seckillGoodsId,
                                         Long userId,
                                         String clientRequestId,
                                         Integer purchaseQuantity) {
        try {
            stringRedisTemplate.execute(
                    RELEASE_RESERVATION_SCRIPT,
                    List.of(buildStockKey(seckillGoodsId), buildUserKey(seckillGoodsId, userId)),
                    clientRequestId,
                    String.valueOf(purchaseQuantity));
        } catch (RuntimeException ex) {
            log.error("Failed to release v3 Redis purchase reservation: goodsId={}, userId={}", seckillGoodsId, userId, ex);
        }
    }

    private void cacheGoods(SeckillGoodsDetailVO goodsDetailVO) {
        validateWarmUpPayload(goodsDetailVO);

        CachedGoods cachedGoods = CachedGoods.from(goodsDetailVO);
        Duration ttl = calculateCacheTtl(goodsDetailVO.getEndTime());
        Map<String, String> goodsInfo = new HashMap<>();
        goodsInfo.put("seckillGoodsId", String.valueOf(goodsDetailVO.getSeckillGoodsId()));
        goodsInfo.put("activityId", String.valueOf(goodsDetailVO.getActivityId()));
        goodsInfo.put("productId", String.valueOf(goodsDetailVO.getProductId()));
        goodsInfo.put("seckillPrice", goodsDetailVO.getSeckillPrice().toPlainString());
        goodsInfo.put("limitPerUser", String.valueOf(goodsDetailVO.getLimitPerUser()));
        goodsInfo.put("activityStatus", String.valueOf(goodsDetailVO.getActivityStatus()));
        goodsInfo.put("productStatus", String.valueOf(goodsDetailVO.getProductStatus()));
        goodsInfo.put("startMillis", String.valueOf(toEpochMillis(goodsDetailVO.getStartTime())));
        goodsInfo.put("endMillis", String.valueOf(toEpochMillis(goodsDetailVO.getEndTime())));

        try {
            stringRedisTemplate.opsForHash().delete(cachedGoods.infoKey(), "empty");
            stringRedisTemplate.opsForHash().putAll(cachedGoods.infoKey(), goodsInfo);
            stringRedisTemplate.opsForValue().set(cachedGoods.stockKey(), String.valueOf(goodsDetailVO.getAvailableStock()), ttl);
            stringRedisTemplate.expire(cachedGoods.infoKey(), ttl);
            addValidGoodsId(goodsDetailVO.getSeckillGoodsId());
        } catch (RuntimeException ex) {
            log.error("Failed to warm up v3 Redis goods cache: {}", goodsDetailVO.getSeckillGoodsId(), ex);
            throw new BizException(ResultCode.CACHE_WARM_UP_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private void cacheEmptyGoods(Long id) {
        String infoKey = buildInfoKey(id);
        try {
            stringRedisTemplate.opsForHash().put(infoKey, "empty", "1");
            stringRedisTemplate.expire(infoKey, withJitter(EMPTY_GOODS_TTL, 10));
            stringRedisTemplate.delete(buildStockKey(id));
            removeValidGoodsId(id);
        } catch (RuntimeException ex) {
            log.warn("Failed to cache empty v3 Redis goods marker: {}", id, ex);
        }
    }

    private void ensureValidGoodsId(Long id) {
        ensureValidIdsLoaded();

        Boolean valid;
        try {
            valid = stringRedisTemplate.opsForSet().isMember(VALID_IDS_KEY, String.valueOf(id));
        } catch (RuntimeException ex) {
            log.error("Failed to check v3 valid goods id set: {}", id, ex);
            throw new BizException(ResultCode.CONFIGURATION_ERROR, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        if (!Boolean.TRUE.equals(valid)) {
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }
    }

    private void ensureValidIdsLoaded() {
        if (isValidIdsLoaded()) {
            return;
        }

        loadValidIdsWithLock();
    }

    private boolean isValidIdsLoaded() {
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.hasKey(VALID_IDS_LOADED_KEY))
                    && Boolean.TRUE.equals(stringRedisTemplate.hasKey(VALID_IDS_KEY));
        } catch (RuntimeException ex) {
            log.error("Failed to check v3 valid goods id cache", ex);
            throw new BizException(ResultCode.CONFIGURATION_ERROR, HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private void loadValidIdsWithLock() {
        String lockValue = UUID.randomUUID().toString();
        boolean locked = tryAcquireGenericLock(VALID_IDS_LOAD_LOCK_KEY, lockValue, VALID_IDS_LOAD_LOCK_TTL);

        if (locked) {
            try {
                if (!isValidIdsLoaded()) {
                    loadValidIdsFromDb();
                }
                return;
            } finally {
                releaseLoadLock(VALID_IDS_LOAD_LOCK_KEY, lockValue);
            }
        }

        for (int i = 0; i < 10; i++) {
            sleepQuietly(LOAD_LOCK_WAIT);
            if (isValidIdsLoaded()) {
                return;
            }
        }

        loadValidIdsFromDb();
    }

    private void loadValidIdsFromDb() {
        List<Long> validIds = seckillGoodsMapper.selectExistingSeckillGoodsIds();
        Duration ttl = validIds.isEmpty()
                ? withJitter(VALID_IDS_EMPTY_TTL, 10)
                : withJitter(VALID_IDS_TTL, 30);

        try {
            stringRedisTemplate.delete(VALID_IDS_KEY);
            stringRedisTemplate.opsForSet().add(VALID_IDS_KEY, buildValidIdMembers(validIds));
            stringRedisTemplate.expire(VALID_IDS_KEY, ttl);
            stringRedisTemplate.opsForValue().set(VALID_IDS_LOADED_KEY, "1", ttl);
        } catch (RuntimeException ex) {
            log.error("Failed to load v3 valid goods id cache", ex);
            throw new BizException(ResultCode.CONFIGURATION_ERROR, HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private String[] buildValidIdMembers(List<Long> validIds) {
        String[] members = new String[validIds.size() + 1];
        members[0] = VALID_IDS_SENTINEL;
        for (int i = 0; i < validIds.size(); i++) {
            members[i + 1] = String.valueOf(validIds.get(i));
        }
        return members;
    }

    private void addValidGoodsId(Long id) {
        Duration ttl = withJitter(VALID_IDS_TTL, 30);
        try {
            stringRedisTemplate.opsForSet().add(VALID_IDS_KEY, VALID_IDS_SENTINEL, String.valueOf(id));
            stringRedisTemplate.expire(VALID_IDS_KEY, ttl);
            stringRedisTemplate.opsForValue().set(VALID_IDS_LOADED_KEY, "1", ttl);
        } catch (RuntimeException ex) {
            log.warn("Failed to add v3 valid goods id cache: {}", id, ex);
        }
    }

    private void removeValidGoodsId(Long id) {
        try {
            stringRedisTemplate.opsForSet().remove(VALID_IDS_KEY, String.valueOf(id));
        } catch (RuntimeException ex) {
            log.warn("Failed to remove v3 valid goods id cache: {}", id, ex);
        }
    }

    private CachedGoods getCachedGoods(Long id) {
        CachedGoods cachedGoods = readCachedGoods(id);
        if (cachedGoods != null) {
            return cachedGoods;
        }
        return loadCachedGoodsWithMutex(id, false);
    }

    private CachedGoods reloadCachedGoodsFromDb(Long id) {
        return loadCachedGoodsWithMutex(id, true);
    }

    private CachedGoods readCachedGoods(Long id) {
        Map<Object, Object> values;
        try {
            values = stringRedisTemplate.opsForHash().entries(buildInfoKey(id));
        } catch (RuntimeException ex) {
            log.error("Failed to read v3 Redis goods cache: {}", id, ex);
            throw new BizException(ResultCode.CONFIGURATION_ERROR, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        if (values.isEmpty()) {
            return null;
        }
        if ("1".equals(String.valueOf(values.get("empty")))) {
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }

        try {
            return CachedGoods.from(values);
        } catch (IllegalArgumentException ex) {
            log.warn("Malformed v3 Redis goods cache, will reload from DB: {}", id, ex);
            deleteGoodsCache(id);
            return null;
        }
    }

    private CachedGoods loadCachedGoodsWithMutex(Long id, boolean forceReload) {
        String lockKey = buildLoadLockKey(id);
        String lockValue = UUID.randomUUID().toString();
        boolean locked = tryAcquireLoadLock(lockKey, lockValue);

        if (locked) {
            try {
                CachedGoods cachedGoods = forceReload ? null : readCachedGoods(id);
                if (!forceReload && cachedGoods != null) {
                    return cachedGoods;
                }
                return loadGoodsFromDbAndCache(id);
            } finally {
                releaseLoadLock(lockKey, lockValue);
            }
        }

        for (int i = 0; i < 3; i++) {
            sleepQuietly(withJitter(LOAD_LOCK_WAIT, 10));
            CachedGoods cachedGoods = readCachedGoods(id);
            if (cachedGoods != null) {
                return cachedGoods;
            }
        }
        return loadGoodsFromDbAndCache(id);
    }

    private CachedGoods loadGoodsFromDbAndCache(Long id) {
        SeckillGoodsDetailVO goodsDetailVO = seckillGoodsMapper.selectDetailById(id);
        if (goodsDetailVO == null) {
            cacheEmptyGoods(id);
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }
        cacheGoods(goodsDetailVO);
        return CachedGoods.from(goodsDetailVO);
    }

    private PreDeductResult preDeductInRedis(CachedGoods cachedGoods,
                                             SeckillPurchaseRequestDTO requestDTO,
                                             String messageId,
                                             String orderNo) {
        String result;
        try {
            result = stringRedisTemplate.execute(
                    PURCHASE_SCRIPT,
                    List.of(cachedGoods.infoKey(), cachedGoods.stockKey(), cachedGoods.userKey(requestDTO.getUserId())),
                    String.valueOf(System.currentTimeMillis()),
                    requestDTO.getClientRequestId(),
                    String.valueOf(requestDTO.getPurchaseQuantity()),
                    String.valueOf(cachedGoods.ttlSeconds()),
                    messageId,
                    orderNo);
        } catch (RuntimeException ex) {
            log.error("Failed to execute v3 Redis purchase script: {}", cachedGoods.seckillGoodsId(), ex);
            throw new BizException(ResultCode.CONFIGURATION_ERROR, HttpStatus.INTERNAL_SERVER_ERROR);
        }
        return PreDeductResult.parse(result);
    }

    private boolean tryAcquireLoadLock(String lockKey, String lockValue) {
        return tryAcquireGenericLock(lockKey, lockValue, LOAD_LOCK_TTL);
    }

    private boolean tryAcquireGenericLock(String lockKey, String lockValue, Duration ttl) {
        try {
            Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, lockValue, ttl);
            return Boolean.TRUE.equals(locked);
        } catch (RuntimeException ex) {
            log.warn("Failed to acquire v3 Redis lock: {}", lockKey, ex);
            return false;
        }
    }

    private void releaseLoadLock(String lockKey, String lockValue) {
        try {
            stringRedisTemplate.execute(RELEASE_LOAD_LOCK_SCRIPT, List.of(lockKey), lockValue);
        } catch (RuntimeException ex) {
            log.warn("Failed to release v3 Redis goods load lock: {}", lockKey, ex);
        }
    }

    private void deleteGoodsCache(Long id) {
        try {
            stringRedisTemplate.delete(List.of(buildInfoKey(id), buildStockKey(id)));
        } catch (RuntimeException ex) {
            log.warn("Failed to delete malformed v3 Redis goods cache: {}", id, ex);
        }
    }

    private SeckillOrderCreateMessage buildMessage(CachedGoods cachedGoods,
                                                   SeckillPurchaseRequestDTO requestDTO,
                                                   String messageId,
                                                   String orderNo,
                                                   Long remainingStock) {
        SeckillOrderCreateMessage message = new SeckillOrderCreateMessage();
        message.setMessageVersion(1);
        message.setMessageId(messageId);
        message.setOrderNo(orderNo);
        message.setSeckillGoodsId(cachedGoods.seckillGoodsId());
        message.setUserId(requestDTO.getUserId());
        message.setClientRequestId(requestDTO.getClientRequestId());
        message.setPurchaseQuantity(requestDTO.getPurchaseQuantity());
        message.setActivityId(cachedGoods.activityId());
        message.setProductId(cachedGoods.productId());
        message.setSeckillPrice(cachedGoods.seckillPrice());
        message.setRemainingStock(remainingStock);
        message.setAcceptedAt(LocalDateTime.now());
        return message;
    }

    private void validatePurchaseRequest(SeckillPurchaseRequestDTO requestDTO) {
        if (requestDTO.getUserId() == null || requestDTO.getUserId() <= 0) {
            throw new BizException(ResultCode.INVALID_PARAM, HttpStatus.BAD_REQUEST);
        }
        if (requestDTO.getClientRequestId() == null || requestDTO.getClientRequestId().isBlank()) {
            throw new BizException(ResultCode.REQUEST_ID_MISSING, HttpStatus.BAD_REQUEST);
        }
        if (!Integer.valueOf(1).equals(requestDTO.getPurchaseQuantity())) {
            throw new BizException(ResultCode.UNSUPPORTED_PURCHASE_QUANTITY, HttpStatus.BAD_REQUEST);
        }
    }

    private void validateGoodsId(Long id) {
        if (id == null || id <= 0) {
            throw new BizException(ResultCode.INVALID_PARAM, HttpStatus.BAD_REQUEST);
        }
    }

    private void validateWarmUpPayload(SeckillGoodsDetailVO goodsDetailVO) {
        if (goodsDetailVO.getSeckillGoodsId() == null
                || goodsDetailVO.getActivityId() == null
                || goodsDetailVO.getProductId() == null
                || goodsDetailVO.getSeckillPrice() == null
                || goodsDetailVO.getAvailableStock() == null
                || goodsDetailVO.getLimitPerUser() == null
                || goodsDetailVO.getActivityStatus() == null
                || goodsDetailVO.getProductStatus() == null
                || goodsDetailVO.getStartTime() == null
                || goodsDetailVO.getEndTime() == null) {
            throw new BizException(ResultCode.CONFIGURATION_ERROR, HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private void applyV3Availability(SeckillGoodsDetailVO goodsDetailVO) {
        PurchaseAvailability purchaseAvailability = calculateV3Availability(goodsDetailVO);
        goodsDetailVO.setCanPurchase(purchaseAvailability.canPurchase());
        goodsDetailVO.setPurchaseDisabledReason(purchaseAvailability.errorCode() == null
                ? null
                : purchaseAvailability.errorCode().getMessage());
    }

    private PurchaseAvailability calculateV3Availability(SeckillGoodsDetailVO detailVO) {
        LocalDateTime now = LocalDateTime.now();

        if (!isActivityEnabled(detailVO.getActivityStatus())) {
            return new PurchaseAvailability(false, ResultCode.ACTIVITY_UNAVAILABLE);
        }

        if (detailVO.getProductStatus() == null || detailVO.getProductStatus() != PRODUCT_STATUS_ONLINE) {
            return new PurchaseAvailability(false, ResultCode.PRODUCT_OFFLINE);
        }

        if (detailVO.getStartTime() == null || detailVO.getEndTime() == null) {
            return new PurchaseAvailability(false, ResultCode.TIME_CONFIG_INVALID);
        }

        if (now.isBefore(detailVO.getStartTime())) {
            return new PurchaseAvailability(false, ResultCode.ACTIVITY_NOT_STARTED);
        }

        if (now.isAfter(detailVO.getEndTime())) {
            return new PurchaseAvailability(false, ResultCode.ACTIVITY_ENDED);
        }

        if (detailVO.getAvailableStock() == null || detailVO.getAvailableStock() <= 0) {
            return new PurchaseAvailability(false, ResultCode.STOCK_NOT_ENOUGH);
        }

        return new PurchaseAvailability(true, null);
    }

    private boolean isActivityEnabled(Integer activityStatus) {
        return Integer.valueOf(ACTIVITY_STATUS_ENABLED).equals(activityStatus);
    }

    private BizException toBizException(String status) {
        ResultCode resultCode = switch (status) {
            case REPEAT_PURCHASE -> ResultCode.REPEAT_PURCHASE;
            case "STOCK_NOT_ENOUGH" -> ResultCode.STOCK_NOT_ENOUGH;
            case "UNSUPPORTED_PURCHASE_QUANTITY" -> ResultCode.UNSUPPORTED_PURCHASE_QUANTITY;
            case "GOODS_UNAVAILABLE" -> ResultCode.GOODS_UNAVAILABLE;
            case "ACTIVITY_UNAVAILABLE" -> ResultCode.ACTIVITY_UNAVAILABLE;
            case "PRODUCT_OFFLINE" -> ResultCode.PRODUCT_OFFLINE;
            case "ACTIVITY_NOT_STARTED" -> ResultCode.ACTIVITY_NOT_STARTED;
            case "ACTIVITY_ENDED" -> ResultCode.ACTIVITY_ENDED;
            case "EXCEED_LIMIT_PER_USER" -> ResultCode.EXCEED_LIMIT_PER_USER;
            case "TIME_CONFIG_INVALID" -> ResultCode.TIME_CONFIG_INVALID;
            case "GOODS_NOT_FOUND" -> ResultCode.GOODS_NOT_FOUND;
            case CACHE_MISSING -> ResultCode.CONFIGURATION_ERROR;
            default -> ResultCode.INTERNAL_ERROR;
        };
        return new BizException(resultCode, resolveHttpStatus(resultCode));
    }

    private SeckillPurchaseResultVO buildPendingResult(Long seckillGoodsId, SeckillPurchaseRequestDTO requestDTO) {
        return buildPendingResult(seckillGoodsId, requestDTO.getUserId(), requestDTO.getClientRequestId());
    }

    private SeckillPurchaseResultVO buildPendingResult(Long seckillGoodsId, Long userId, String clientRequestId) {
        SeckillPurchaseResultVO responseVO = new SeckillPurchaseResultVO();
        responseVO.setRequestStatus(PENDING);
        responseVO.setSeckillGoodsId(seckillGoodsId);
        responseVO.setUserId(userId);
        responseVO.setClientRequestId(clientRequestId);
        return responseVO;
    }

    private SeckillPurchaseResultVO buildSuccessResult(Long seckillGoodsId,
                                                       SeckillPurchaseRequestDTO requestDTO,
                                                       Long orderId,
                                                       String orderNo,
                                                       Integer orderStatus) {
        return buildSuccessResult(seckillGoodsId, requestDTO.getUserId(), requestDTO.getClientRequestId(), orderId, orderNo, orderStatus);
    }

    private SeckillPurchaseResultVO buildSuccessResult(Long seckillGoodsId,
                                                       Long userId,
                                                       String clientRequestId,
                                                       Long orderId,
                                                       String orderNo,
                                                       Integer orderStatus) {
        SeckillPurchaseResultVO responseVO = new SeckillPurchaseResultVO();
        responseVO.setRequestStatus(SUCCESS);
        responseVO.setSeckillGoodsId(seckillGoodsId);
        responseVO.setUserId(userId);
        responseVO.setClientRequestId(clientRequestId);
        responseVO.setOrderId(orderId);
        responseVO.setOrderNo(orderNo);
        responseVO.setOrderStatus(orderStatus);
        return responseVO;
    }

    private SeckillPurchaseResultVO buildFailedResult(Long seckillGoodsId,
                                                      SeckillPurchaseRequestDTO requestDTO,
                                                      Integer failureCode,
                                                      String failureMessage) {
        return buildFailedResult(seckillGoodsId, requestDTO.getUserId(), requestDTO.getClientRequestId(), failureCode, failureMessage);
    }

    private SeckillPurchaseResultVO buildFailedResult(Long seckillGoodsId,
                                                      Long userId,
                                                      String clientRequestId,
                                                      Integer failureCode,
                                                      String failureMessage) {
        SeckillPurchaseResultVO responseVO = new SeckillPurchaseResultVO();
        responseVO.setRequestStatus(FAILED);
        responseVO.setSeckillGoodsId(seckillGoodsId);
        responseVO.setUserId(userId);
        responseVO.setClientRequestId(clientRequestId);
        responseVO.setFailureCode(failureCode == null ? ResultCode.PURCHASE_FAILED.getCode() : failureCode);
        responseVO.setFailureMessage(failureMessage == null || failureMessage.isBlank()
                ? ResultCode.PURCHASE_FAILED.getMessage()
                : failureMessage);
        return responseVO;
    }

    private HttpStatus resolveHttpStatus(ResultCode resultCode) {
        return switch (resultCode) {
            case INVALID_PARAM, PARAM_MISSING, PARAM_TYPE_MISMATCH, UNSUPPORTED_PURCHASE_QUANTITY, REQUEST_ID_MISSING ->
                    HttpStatus.BAD_REQUEST;
            case GOODS_NOT_FOUND, ACTIVITY_NOT_FOUND, PRODUCT_NOT_FOUND, PURCHASE_REQUEST_NOT_FOUND ->
                    HttpStatus.NOT_FOUND;
            case STOCK_NOT_ENOUGH, PRODUCT_OFFLINE, ACTIVITY_NOT_STARTED, ACTIVITY_ENDED,
                 GOODS_UNAVAILABLE, ACTIVITY_UNAVAILABLE, REPEAT_PURCHASE,
                 EXCEED_LIMIT_PER_USER, REQUEST_DUPLICATED, PURCHASE_FAILED ->
                    HttpStatus.OK;
            case SUCCESS, USER_RECORD_STATUS_INVALID, ORDER_CREATE_FAILED, ORDER_NOT_FOUND,
                 ORDER_STATUS_INVALID, DEDUCT_STOCK_FAILED, USER_RECORD_CREATE_FAILED,
                 USER_RECORD_UPDATE_FAILED, STOCK_LOG_CREATE_FAILED, CONFIGURATION_ERROR,
                 DATABASE_ERROR, TIME_CONFIG_INVALID, INTERNAL_ERROR, CACHE_WARM_UP_FAILED,
                 MQ_SEND_FAILED ->
                    HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private String generateOrderNo() {
        return "SK" + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }

    private void sleepQuietly(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static String buildInfoKey(Long seckillGoodsId) {
        return KEY_PREFIX + seckillGoodsId + ":info";
    }

    private static String buildStockKey(Long seckillGoodsId) {
        return KEY_PREFIX + seckillGoodsId + ":stock";
    }

    private static String buildUserKey(Long seckillGoodsId, Long userId) {
        return KEY_PREFIX + seckillGoodsId + ":user:" + userId;
    }

    private static String buildLoadLockKey(Long seckillGoodsId) {
        return KEY_PREFIX + seckillGoodsId + ":load-lock";
    }

    private static String buildWarmupLockKey(Long seckillGoodsId) {
        return KEY_PREFIX + seckillGoodsId + ":warmup-lock";
    }

    private static long toEpochMillis(LocalDateTime value) {
        return value.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static Duration calculateCacheTtl(LocalDateTime endTime) {
        Duration ttl = Duration.between(LocalDateTime.now(), endTime.plusMinutes(10));
        if (ttl.isNegative() || ttl.isZero()) {
            return Duration.ofMinutes(10);
        }
        return ttl;
    }

    private static Duration withJitter(Duration base, int maxJitterSeconds) {
        if (maxJitterSeconds <= 0) {
            return base;
        }
        return base.plusSeconds(ThreadLocalRandom.current().nextInt(maxJitterSeconds + 1));
    }

    private static String requiredString(Map<Object, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            throw new IllegalArgumentException("missing Redis goods field: " + key);
        }
        return String.valueOf(value);
    }

    private static long userStateTtlSeconds() {
        return MIN_USER_STATE_TTL.toSeconds();
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Integer intValue(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return Integer.valueOf(String.valueOf(value));
    }

    private static Long longValue(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return Long.valueOf(String.valueOf(value));
    }

    private record CachedGoods(Long seckillGoodsId,
                               Long activityId,
                               Long productId,
                               BigDecimal seckillPrice,
                               Long endMillis) {

        static CachedGoods from(SeckillGoodsDetailVO goodsDetailVO) {
            return new CachedGoods(
                    goodsDetailVO.getSeckillGoodsId(),
                    goodsDetailVO.getActivityId(),
                    goodsDetailVO.getProductId(),
                    goodsDetailVO.getSeckillPrice(),
                    toEpochMillis(goodsDetailVO.getEndTime()));
        }

        static CachedGoods from(Map<Object, Object> values) {
            return new CachedGoods(
                    Long.valueOf(requiredString(values, "seckillGoodsId")),
                    Long.valueOf(requiredString(values, "activityId")),
                    Long.valueOf(requiredString(values, "productId")),
                    new BigDecimal(requiredString(values, "seckillPrice")),
                    Long.valueOf(requiredString(values, "endMillis")));
        }

        String infoKey() {
            return buildInfoKey(seckillGoodsId);
        }

        String stockKey() {
            return buildStockKey(seckillGoodsId);
        }

        String userKey(Long userId) {
            return buildUserKey(seckillGoodsId, userId);
        }

        long ttlSeconds() {
            long goodsTtl = ((endMillis + Duration.ofMinutes(10).toMillis()) - System.currentTimeMillis()) / 1000;
            return Math.max(goodsTtl, MIN_USER_STATE_TTL.toSeconds());
        }
    }

    public record PurchaseState(String status,
                                String clientRequestId,
                                Long orderId,
                                String orderNo,
                                Integer orderStatus,
                                Integer failureCode,
                                String failureMessage) {
    }

    private record PurchaseAvailability(boolean canPurchase, ResultCode errorCode) {
    }

    private record PreDeductResult(String status,
                                   Long remainingStock,
                                   Long orderId,
                                   String orderNo,
                                   Integer orderStatus,
                                   Integer failureCode,
                                   String failureMessage) {

        static PreDeductResult parse(String result) {
            if (result == null || result.isBlank()) {
                return new PreDeductResult("INTERNAL_ERROR", null, null, null, null, null, null);
            }

            String[] parts = result.split("\\|", -1);
            if (parts.length == 0) {
                return new PreDeductResult("INTERNAL_ERROR", null, null, null, null, null, null);
            }
            if (OK.equals(parts[0]) && parts.length >= 2) {
                return new PreDeductResult(OK, Long.valueOf(parts[1]), null, null, null, null, null);
            }
            if (SUCCESS.equals(parts[0]) && parts.length >= 4) {
                return new PreDeductResult(SUCCESS, null, longValue(parts[1]), parts[2], intValue(parts[3]), null, null);
            }
            if (FAILED.equals(parts[0]) && parts.length >= 3) {
                return new PreDeductResult(FAILED, null, null, null, null, intValue(parts[1]), parts[2]);
            }

            return new PreDeductResult(parts[0], null, null, null, null, null, null);
        }
    }
}
