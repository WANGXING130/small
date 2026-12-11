package com.mall.arch;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 单体内部边界护栏：跨域只能通过 service/port/event，不能直接访问其他域的 repository/entity。
 * 规则是硬约束，新增或现有违规都会让构建失败。
 */
@AnalyzeClasses(packages = "com.mall", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureBoundaryTest {

    /**
     * Redis 基础设施不能反向依赖业务 service（之前 SeckillLuaExecutor -> SeckillActivityGuard 的循环）。
     */
    @ArchTest
    static final ArchRule redisShouldNotDependOnSeckillService =
            noClasses().that().resideInAPackage("com.mall.seckill.core.redis..")
                    .should().dependOnClassesThat()
                    .resideInAPackage("com.mall.seckill.core.service..");

    /**
     * 秒杀域不能直接访问交易/支付域的 repository 或 entity，跨域要走 service/port。
     */
    @ArchTest
    static final ArchRule seckillShouldNotTouchOtherDomainPersistence =
            noClasses().that().resideInAPackage("com.mall.seckill..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade..repository..",
                            "com.mall.trade..entity..",
                            "com.mall.payment..repository..",
                            "com.mall.payment..entity..");

    /**
     * 交易域不能直接访问秒杀/支付域的 repository 或 entity。
     */
    @ArchTest
    static final ArchRule tradeShouldNotTouchOtherDomainPersistence =
            noClasses().that().resideInAPackage("com.mall.trade..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.seckill..repository..",
                            "com.mall.seckill..entity..",
                            "com.mall.payment..repository..",
                            "com.mall.payment..entity..");

    /**
     * 支付域不能直接访问交易/秒杀域的 repository 或 entity。
     */
    @ArchTest
    static final ArchRule paymentShouldNotTouchOtherDomainPersistence =
            noClasses().that().resideInAPackage("com.mall.payment..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade..repository..",
                            "com.mall.trade..entity..",
                            "com.mall.seckill..repository..",
                            "com.mall.seckill..entity..");

    /**
     * 关单域不能直接访问订单/支付域的 repository 或 entity。
     */
    @ArchTest
    static final ArchRule closeShouldNotTouchOtherDomainPersistence =
            noClasses().that().resideInAPackage("com.mall.close..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.mall.trade..repository..",
                            "com.mall.trade..entity..",
                            "com.mall.seckill..repository..",
                            "com.mall.seckill..entity..",
                            "com.mall.payment..repository..",
                            "com.mall.payment..entity..");

    /**
     * 事务边界只能放在应用服务/事务服务上，不能落到 repository 或 controller。
     */
    @ArchTest
    static final ArchRule transactionalMethodsOnlyInServiceLayer =
            methods().that().areAnnotatedWith(Transactional.class)
                    .should().beDeclaredInClassesThat()
                    .resideInAnyPackage("..service..", "..tx..", "..admin..");

    /**
     * JdbcTemplate 只允许出现在 repository 层，避免 SQL 从 service 漏下去。
     */
    @ArchTest
    static final ArchRule jdbcTemplateOnlyInRepositories =
            noClasses().that().resideOutsideOfPackage("..repository..")
                    .should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class);

    /**
     * controller 只放在各域的 controller 包，不能散落到 repository/service 包。
     */
    @ArchTest
    static final ArchRule controllersOnlyInWebLayer =
            classes().that().areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
                    .should().resideInAnyPackage("..controller..")
                    .allowEmptyShould(true);
}
