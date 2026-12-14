package com.mall.arch;

import com.mall.archunit.SharedArchRules;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * 单体内部边界护栏（service classpath）。规则是硬约束，新增或现有违规都会让构建失败。
 */
@AnalyzeClasses(packages = "com.mall", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureBoundaryTest {

    @ArchTest
    static final ArchRule redisShouldNotDependOnSeckillService =
            SharedArchRules.REDIS_SHOULD_NOT_DEPEND_ON_SECKILL_SERVICE;

    @ArchTest
    static final ArchRule seckillShouldNotTouchOtherDomainPersistence =
            SharedArchRules.SECKILL_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE;

    @ArchTest
    static final ArchRule tradeShouldNotTouchOtherDomainPersistence =
            SharedArchRules.TRADE_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE;

    @ArchTest
    static final ArchRule paymentShouldNotTouchOtherDomainPersistence =
            SharedArchRules.PAYMENT_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE;

    @ArchTest
    static final ArchRule closeShouldNotTouchOtherDomainPersistence =
            SharedArchRules.CLOSE_SHOULD_NOT_TOUCH_OTHER_DOMAIN_PERSISTENCE;

    @ArchTest
    static final ArchRule transactionalMethodsOnlyInServiceLayer =
            SharedArchRules.TRANSACTIONAL_METHODS_ONLY_IN_SERVICE_LAYER;

    @ArchTest
    static final ArchRule jdbcTemplateOnlyInRepositories =
            SharedArchRules.JDBC_TEMPLATE_ONLY_IN_REPOSITORIES;

    @ArchTest
    static final ArchRule closeShouldNotDependOnOtherDomains =
            SharedArchRules.CLOSE_SHOULD_NOT_DEPEND_ON_OTHER_DOMAINS;

    @ArchTest
    static final ArchRule paymentShouldNotDependOnOtherDomainImplementation =
            SharedArchRules.PAYMENT_SHOULD_NOT_DEPEND_ON_OTHER_DOMAIN_IMPLEMENTATION;

    @ArchTest
    static final ArchRule seckillAdminShouldNotDependOnTradeImplementation =
            SharedArchRules.SECKILL_ADMIN_SHOULD_NOT_DEPEND_ON_TRADE_IMPLEMENTATION;

    @ArchTest
    static final ArchRule mybatisMappersOnlyInRepositories =
            SharedArchRules.MYBATIS_MAPPERS_ONLY_IN_REPOSITORIES;

    @ArchTest
    static final ArchRule mybatisMappersOnlyUsedByRepositories =
            SharedArchRules.MYBATIS_MAPPERS_ONLY_USED_BY_REPOSITORIES;

    @ArchTest
    static final ArchRule controllersOnlyInWebLayer =
            SharedArchRules.CONTROLLERS_ONLY_IN_WEB_LAYER;
}
