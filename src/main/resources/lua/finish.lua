-- A late or duplicate delivery must never release another order's reservation.
local current = redis.call('HGET', KEYS[1], ARGV[1])
if current ~= 'PENDING:' .. ARGV[2] then return 0 end
redis.call('HSET', KEYS[1], ARGV[1], ARGV[4] .. ':' .. ARGV[2])
redis.call('HINCRBY', KEYS[1], 'pending', -1)
if ARGV[4] == 'CANCELLED' then
    redis.call('HINCRBY', KEYS[1], 'available', 1)
elseif ARGV[4] == 'REJECTED' then
    redis.call('HSET', KEYS[1], 'available', 0)
end
redis.call('ZREM', KEYS[2], ARGV[3])
return 1
