package jforgame.orm.core;

import jforgame.orm.entity.BaseEntity;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class FullFieldUpdateTest {
    @Test
    public void updateBindsAllMappedFieldsIncludingNullUsingOneSqlShape() throws Exception {
        OrmBridge bridge = new OrmBridge();
        bridge.setTableName("player");
        bridge.addUniqueKey("id");
        bridge.addPropertyColumnOverride("name", "player_name");
        for (Field field : Player.class.getDeclaredFields()) {
            bridge.addFieldMetadata(field.getName(), FieldMetaData.valueOf(field));
        }
        Player entity = new Player();
        entity.afterLoad();
        entity.gold = 100;
        entity.beforeSave();

        String expectedSql = "UPDATE player SET `gold` = ?, `id` = ?, `player_name` = ? WHERE `id` = ?";
        assertEquals(expectedSql, SqlFactory.createUpdatePreparedSql(bridge));
        assertEquals(Arrays.asList(100, 7L, "Alice", 7L),
                SqlParameterUtils.getUpdateParameters(entity, bridge));

        entity.afterSave();
        entity.name = null;
        entity.beforeSave();
        assertEquals(expectedSql, SqlFactory.createUpdatePreparedSql(bridge));
        assertEquals(Arrays.asList(100, 7L, null, 7L),
                SqlParameterUtils.getUpdateParameters(entity, bridge));
    }

    public static final class Player extends BaseEntity<Long> {
        private Long id = 7L;
        private int gold;
        private String name = "Alice";

        @Override
        public Long getId() {
            return id;
        }
    }
}
