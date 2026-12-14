package com.mall.archunit;

import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 单体内部边界护栏，供 service/consumer/job 各自的 ArchUnit 测试复用。
 *
 * <p>规则全部是硬约束；用类名字符串引用 Spring 类型，避免规则模块引入业务依赖。</p>
 */
public final class SharedArchRules {

    private SharedArchRules() {
    }

    /**
     * Redis 基础设施不能反向依赖业务 service。
     */
    public static final ArchRule REDIS_SHOULD_NOT_DEPEND_ON_SECKILL_SERVICE =
            noClasses().that().resideInAPackage("com.mall.seckill.core.redis..")
                    .should().dependOnClassesThat()
                    .resideInAPackage("com.mall.seckill.core.service..");

    /**
     * 秒杀域不能直接访问交易/支付域的 repository 或 entity，跨域要走 service/port。
     */
    public static final ArchRule SECKILL_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE =
            noClasses().that().resideInAPackage("com.mall.seckill..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade..repository..",
                            "com.mall.trade..entity..",
                            "com.mall.payment..repository..",
                            "com.mall.payment..entity..");

    /**
     * 交易域不能直接访问秒杀/支付域的 repository 或 entity。
     */
    public static final ArchRule TRADE_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE =
            noClasses().that().resideInAPackage("com.mall.trade..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.seckill..repository..",
                            "com.mall.seckill..entity..",
                            "com.mall.payment..repository..",
                            "com.mall.payment..entity..");

    /**
     * 支付域不能直接访问交易/秒杀域的 repository 或 entity。
     */
    public static final ArchRule PAYMENT_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE =
            noClasses().that().resideInAPackage("com.mall.payment..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade..repository..",
                            "com.mall.trade..entity..",
                            "com.mall.seckill..repository..",
                            "com.mall.seckill..entity..");

    /**
     * 关单域不能直接访问订单/支付域的 repository 或 entity。
     */
    /**
     * close 只能依赖 API/端口，不能依赖其他领域的实现。
     */
    public static final ArchRule CLOSE_SHOULD_NOT_DEPEND_ON_OTHER_DOMAINS =
            noClasses().that().resideInAPackage("com.mall.close..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade..",
                            "com.mall.seckill..",
                            "com.mall.payment..")
                    .allowEmptyShould(true);

    /**
     * payment 只能依赖 API/端口，不能依赖 trade/seckill 的实现。
     */
    public static final ArchRule PAYMENT_SHOULD_NOT_DEPEND_ON_OTHER_DOMAIN_IMPLEMENTATION =
            noClasses().that().resideInAPackage("com.mall.payment.service..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade.service..",
                            "com.mall.trade.repository..",
                            "com.mall.trade.entity..",
                            "com.mall.seckill.core..",
                            "com.mall.seckill.service..")
                    .allowEmptyShould(true);

    public static final ArchRule CLOSE_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE =
            noClasses().that().resideInAPackage("com.mall.close..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade..repository..",
                            "com.mall.trade..entity..",
                            "com.mall.seckill..repository..",
                            "com.mall.seckill..entity..",
                            "com.mall.payment..repository..",
                            "com.mall.payment..entity..");

    /**
     * 秒杀管理端只能依赖 trade API/端口，不能依赖 trade 的实现层。
     * 这是 B-06 拆 Saga 的硬护栏。
     */
    public static final ArchRule SECKILL_ADMIN_SHOULD_NOT_DEPEND_ON_TRADE_IMPLEMENTATION =
            noClasses().that().resideInAPackage("com.mall.seckill.admin..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade.service..",
                            "com.mall.trade.repository..",
                            "com.mall.trade.entity..")
                    .allowEmptyShould(true);

    /**
     * 事务边界只能放在应用服务/事务服务上，不能落到 repository 或 controller。
     */
    public static final ArchRule TRANSACTIONAL_METHODS_ONLY_IN_SERVICE_LAYER =
            methods().that().areAnnotatedWith("org.springframework.transaction.annotation.Transactional")
                    .should().beDeclaredInClassesThat()
                    .resideInAnyPackage("..service..", "..tx..", "..admin..");

    /**
     * JdbcTemplate 只允许出现在 repository 层，避免 SQL 从 service 漏下去。
     */
    public static final ArchRule JDBC_TEMPLATE_ONLY_IN_REPOSITORIES =
            noClasses().that().resideOutsideOfPackage("..repository..")
                    .should().dependOnClassesThat()
                    .areAssignableTo("org.springframework.jdbc.core.JdbcTemplate");

    /**
     * MyBatis mapper 只能放在 repository 层，避免 SQL 映射散落到 service/controller。
     */
    public static final ArchRule MYBATIS_MAPPERS_ONLY_IN_REPOSITORIES =
            classes().that().areAnnotatedWith("org.apache.ibatis.annotations.Mapper")
                    .should().resideInAnyPackage("..repository..")
                    .allowEmptyShould(true);

    /**
     * mapper 只能被 repository 适配器使用，service/controller 不能直接注入 mapper。
     */
    public static final ArchRule MYBATIS_MAPPERS_ONLY_USED_BY_REPOSITORIES =
            noClasses().that().resideOutsideOfPackage("..repository..")
                    .should().dependOnClassesThat()
                    .areAnnotatedWith("org.apache.ibatis.annotations.Mapper");

    /**
     * controller 只放在 controller 包，不能散落到 repository/service 包。
     */
    public static final ArchRule CONTROLLERS_ONLY_IN_WEB_LAYER =
            classes().that().areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
                    .should().resideInAnyPackage("..controller..")
                    .allowEmptyShould(true);
}
