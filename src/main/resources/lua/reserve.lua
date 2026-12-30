-- KEYS: campaign hash and durable retry schedule. ARGV: user, order, job.
local key = KEYS[1]
local old = redis.call('HGET', key, ARGV[1])
if old then return old end
local fields = redis.call('HMGET', key, 'starts', 'ends', 'available')
if not fields[1] then return 'MISSING' end
local clock = redis.call('TIME')
local now = clock[1] * 1000 + math.floor(clock[2] / 1000)
if now < tonumber(fields[1]) or now >= tonumber(fields[2]) then return 'CLOSED' end
if tonumber(fields[3]) <= 0 then return 'SOLD_OUT' end
local receipt = 'PENDING:' .. ARGV[2]
redis.call('ZADD', KEYS[2], now, ARGV[3])
redis.call('HINCRBY', key, 'available', -1)
redis.call('HINCRBY', key, 'pending', 1)
redis.call('HSET', key, ARGV[1], receipt)
return receipt
