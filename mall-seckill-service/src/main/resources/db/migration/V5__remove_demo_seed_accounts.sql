-- 移除 V3 中写入的已知密码演示账号。
-- 本地 local profile 启动时由 LocalDemoUserInitializer 按需重建；
-- 生产环境必须通过运维流程单独创建管理员，不能再依赖迁移里的默认密码。
DELETE FROM `app_user`
WHERE (`id` = 1 AND `username` = 'demo'
       AND `password_hash` = '$2b$12$FOADLtKMAnB06NkszXEc9ON0j939KoxcZCAQTbLXSJpdgbsNu7Kwe')
   OR (`id` = 1000 AND `username` = 'admin'
       AND `password_hash` = '$2b$12$ywHju0h08Mg8cq7ylVpprOGmq7POVeBc1AoHW7S1X984mjZBpLVmC');
