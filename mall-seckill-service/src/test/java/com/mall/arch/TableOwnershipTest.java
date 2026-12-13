package com.mall.arch;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 解析所有 mapper XML 的表引用，强制“只能访问本域表”。
 *
 * <p>已知跨域项在 table-ownership.properties 的 allow.* 中显式豁免，
 * 修复后必须删除豁免，否则新增跨域访问会直接让构建失败。</p>
 */
class TableOwnershipTest {

    private static final Pattern NAMESPACE = Pattern.compile("<mapper[^>]*namespace=\"([^\"]+)\"");
    private static final Pattern TABLE = Pattern.compile(
            "(?i)\\b(?:from|join|update|insert\\s+(?:ignore\\s+)?into|delete\\s+from)\\s+`?([a-zA-Z0-9_]+)`?");
    private static final Pattern UPSERT_UPDATE = Pattern.compile(
            "(?i)ON\\s+DUPLICATE\\s+KEY\\s+UPDATE\\s+");

    @Test
    void mappersShouldOnlyUseOwnedTables() throws Exception {
        Properties config = loadOwnership();
        Map<String, Set<String>> owned = ownedTables(config);
        Map<String, Set<String>> allowed = allowedCrossDomain(config);

        Resource[] resources = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:com/mall/**/repository/mapper/*.xml");
        assertThat(resources).as("mapper XML resources").isNotEmpty();

        List<String> violations = new ArrayList<>();
        for (Resource resource : resources) {
            String xml = read(resource);
            String namespace = namespace(xml);
            String domain = domainOf(namespace);
            for (String table : tables(xml)) {
                String owner = ownerOf(owned, table);
                if (owner == null) {
                    violations.add(resource.getFilename() + " (" + namespace + ") references unknown table '"
                            + table + "'");
                } else if (!owner.equals(domain) && !allowed.getOrDefault(domain, Set.of()).contains(table)) {
                    violations.add(resource.getFilename() + " (" + namespace + ") references table '" + table
                            + "' owned by '" + owner + "'");
                }
            }
        }

        assertThat(violations)
                .as("cross-domain table usage; fix it or add a reviewed allow entry")
                .isEmpty();
    }

    private static Properties loadOwnership() throws Exception {
        Properties properties = new Properties();
        try (InputStream in = TableOwnershipTest.class.getClassLoader()
                .getResourceAsStream("table-ownership.properties")) {
            assertThat(in).as("table-ownership.properties").isNotNull();
            properties.load(in);
        }
        return properties;
    }

    private static Map<String, Set<String>> ownedTables(Properties config) {
        Map<String, Set<String>> owned = new HashMap<>();
        for (String key : config.stringPropertyNames()) {
            if (key.startsWith("allow.")) {
                continue;
            }
            owned.put(key, split(config.getProperty(key)));
        }
        return owned;
    }

    private static Map<String, Set<String>> allowedCrossDomain(Properties config) {
        Map<String, Set<String>> allowed = new HashMap<>();
        for (String key : config.stringPropertyNames()) {
            if (key.startsWith("allow.")) {
                allowed.put(key.substring("allow.".length()), split(config.getProperty(key)));
            }
        }
        return allowed;
    }

    private static Set<String> split(String value) {
        Set<String> result = new LinkedHashSet<>();
        for (String part : value.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private static String read(Resource resource) throws Exception {
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String namespace(String xml) {
        Matcher matcher = NAMESPACE.matcher(xml);
        assertThat(matcher.find()).as("mapper namespace").isTrue();
        return matcher.group(1);
    }

    private static String domainOf(String namespace) {
        if (namespace.startsWith("com.mall.seckill.service.auth.")) {
            return "auth";
        }
        if (namespace.startsWith("com.mall.payment.")) {
            return "payment";
        }
        if (namespace.startsWith("com.mall.trade.")) {
            return "trade";
        }
        if (namespace.startsWith("com.mall.seckill.")) {
            return "seckill";
        }
        if (namespace.startsWith("com.mall.close.")) {
            return "close";
        }
        throw new AssertionError("unknown mapper domain: " + namespace);
    }

    private static Set<String> tables(String xml) {
        Set<String> tables = new HashSet<>();
        // 去掉 XML 标签，避免把 <update id="..."> 误判成 UPDATE id
        String sql = xml.replaceAll("<[^>]+>", " ");
        sql = UPSERT_UPDATE.matcher(sql).replaceAll(" ");
        Matcher matcher = TABLE.matcher(sql);
        while (matcher.find()) {
            tables.add(matcher.group(1));
        }
        return tables;
    }

    private static String ownerOf(Map<String, Set<String>> owned, String table) {
        for (Map.Entry<String, Set<String>> entry : owned.entrySet()) {
            if (entry.getValue().contains(table)) {
                return entry.getKey();
            }
        }
        return null;
    }
}
