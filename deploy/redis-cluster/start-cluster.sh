#!/bin/sh
set -e

# 单容器内启动 6 个 Redis 节点（3 主 3 从），全部 announce 到 127.0.0.1，
# 宿主机通过 compose 映射的 7001-7006 访问。仅用于本地技术验证。

for port in 7001 7002 7003 7004 7005 7006; do
    mkdir -p "/data/${port}"
    redis-server \
        --port "${port}" \
        --bind 0.0.0.0 \
        --cluster-enabled yes \
        --cluster-config-file "/data/${port}/nodes.conf" \
        --cluster-node-timeout 5000 \
        --cluster-announce-ip 127.0.0.1 \
        --cluster-announce-port "${port}" \
        --cluster-announce-bus-port "$((port + 10000))" \
        --appendonly yes \
        --dir "/data/${port}" \
        --logfile "/data/${port}/redis.log" \
        --daemonize yes
done

sleep 2

if ! redis-cli -p 7001 cluster info 2>/dev/null | grep -q "cluster_state:ok"; then
    redis-cli --cluster create \
        127.0.0.1:7001 127.0.0.1:7002 127.0.0.1:7003 \
        127.0.0.1:7004 127.0.0.1:7005 127.0.0.1:7006 \
        --cluster-replicas 1 --cluster-yes
fi

tail -f /dev/null
