package com.mall.arch;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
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

    private static final Pattern TABLE = Pattern.compile(
            "(?i)\\b(?:from|join|update|insert\\s+(?:ignore\\s+)?into|delete\\s+from)\\s+`?([a-zA-Z0-9_]+)`?");
    private static final Pattern UPSERT_UPDATE = Pattern.compile(
            "(?i)ON\\s+DUPLICATE\\s+KEY\\s+UPDATE\\s+");
    private static final List<String> STATEMENT_TAGS = List.of("select", "insert", "update", "delete");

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
            Document document = parse(resource);
            String namespace = document.getDocumentElement().getAttribute("namespace");
            String domain = domainOf(namespace);
            Set<String> tables = tables(document);
            assertThat(tables)
                    .as("parsed tables in " + resource.getFilename())
                    .isNotEmpty();
            for (String table : tables) {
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

    private static Document parse(Resource resource) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setValidating(false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        try (InputStream in = resource.getInputStream()) {
            return factory.newDocumentBuilder().parse(in);
        }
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

    private static Set<String> tables(Document document) {
        Set<String> tables = new HashSet<>();
        for (String tag : STATEMENT_TAGS) {
            NodeList nodes = document.getElementsByTagName(tag);
            for (int i = 0; i < nodes.getLength(); i++) {
                String sql = nodes.item(i).getTextContent();
                // CDATA 已被 DOM 展开为文本；这里只处理 upsert 的 UPDATE 列名误判
                sql = UPSERT_UPDATE.matcher(sql).replaceAll(" ");
                Matcher matcher = TABLE.matcher(sql);
                while (matcher.find()) {
                    tables.add(matcher.group(1));
                }
            }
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
