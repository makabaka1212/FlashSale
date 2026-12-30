-- Lease jobs for delivery. Only a terminal receipt may remove a job.
local clock = redis.call('TIME')
local now = clock[1] * 1000 + math.floor(clock[2] / 1000)
local due = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', now, 'LIMIT', 0, ARGV[1])
for _, job in ipairs(due) do
    redis.call('ZADD', KEYS[1], now + tonumber(ARGV[2]), job)
end
return due
