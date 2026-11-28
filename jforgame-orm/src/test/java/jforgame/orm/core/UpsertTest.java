package jforgame.orm.core;

import jforgame.orm.entity.BaseEntity;
import org.junit.Test;

import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class UpsertTest {
    @Test
    public void fullSaveIncludesNullAndOverridesWithoutUpdatingPrimaryKey() throws Exception {
        OrmBridge bridge = bridge(Player.class, "id");
        bridge.addPropertyColumnOverride("name", "player_name");
        Player entity = new Player();
        assertEquals("INSERT INTO player (`gold`, `id`, `player_name`) VALUES (?, ?, ?)"
                        + " ON DUPLICATE KEY UPDATE `gold` = ?, `player_name` = ?",
                SqlFactory.createUpsertPreparedSql(bridge));
        assertEquals(Arrays.asList(100, 7L, null, 100, null),
                SqlParameterUtils.getUpsertParameters(entity, bridge));
    }

    @Test
    public void compositePrimaryKeyIsExcludedFromUpdate() throws Exception {
        OrmBridge bridge = bridge(Player.class, "id", "gold");
        assertEquals("INSERT INTO player (`gold`, `id`, `name`) VALUES (?, ?, ?)"
                        + " ON DUPLICATE KEY UPDATE `name` = ?",
                SqlFactory.createUpsertPreparedSql(bridge));
        assertEquals(Arrays.asList(100, 7L, null, null),
                SqlParameterUtils.getUpsertParameters(new Player(), bridge));
    }

    @Test
    public void primaryKeyOnlyEntityUsesNoOpAssignment() throws Exception {
        OrmBridge bridge = bridge(KeyOnly.class, "id");
        assertEquals("INSERT INTO player (`id`) VALUES (?) ON DUPLICATE KEY UPDATE `id` = `id`",
                SqlFactory.createUpsertPreparedSql(bridge));
        assertEquals(Arrays.asList(7L), SqlParameterUtils.getUpsertParameters(new KeyOnly(), bridge));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void templateBindsOneStatementAndAcceptsZeroAffectedRows() throws Exception {
        OrmBridge bridge = bridge(Player.class, "id");
        Field mappings = OrmProcessor.class.getDeclaredField("classOrmMapper");
        mappings.setAccessible(true);
        Map<Class<?>, OrmBridge> bridges = (Map<Class<?>, OrmBridge>) mappings.get(OrmProcessor.INSTANCE);
        OrmBridge previous = bridges.put(Player.class, bridge);
        List<Object> bound = new ArrayList<>();
        AtomicInteger executions = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        PreparedStatement statement = (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PreparedStatement.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "setObject":
                            assertEquals(bound.size() + 1, args[0]);
                            bound.add(args[1]);
                            return null;
                        case "executeUpdate": executions.incrementAndGet(); return 0;
                        case "close": closes.incrementAndGet(); return null;
                        default: throw new AssertionError("Unexpected JDBC call: " + method);
                    }
                });
        Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("prepareStatement")) {
                        assertEquals(SqlFactory.createUpsertPreparedSql(bridge), args[0]);
                        return statement;
                    }
                    if (method.getName().equals("close")) { closes.incrementAndGet(); return null; }
                    throw new AssertionError("Unexpected connection call: " + method);
                });
        DataSource source = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{DataSource.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getConnection")) { return connection; }
                    throw new AssertionError("Unexpected data source call: " + method);
                });
        try {
            assertEquals(0, new OrmTemplate(source).executeUpsert(new Player()));
            assertEquals(Arrays.asList(100, 7L, null, 100, null), bound);
            assertEquals(1, executions.get());
            assertEquals(2, closes.get());
        } finally {
            if (previous == null) { bridges.remove(Player.class); }
            else { bridges.put(Player.class, previous); }
        }
    }

    private OrmBridge bridge(Class<?> type, String... primaryKeys) throws Exception {
        OrmBridge bridge = new OrmBridge();
        bridge.setTableName("player");
        for (String key : primaryKeys) { bridge.addUniqueKey(key); }
        for (Field field : type.getDeclaredFields()) {
            bridge.addFieldMetadata(field.getName(), FieldMetaData.valueOf(field));
        }
        return bridge;
    }

    public static class Player extends BaseEntity<Long> {
        private Long id = 7L;
        private int gold = 100;
        private String name;
        @Override
        public Long getId() { return id; }
    }

    public static class KeyOnly extends BaseEntity<Long> {
        private Long id = 7L;
        @Override
        public Long getId() { return id; }
    }
}
