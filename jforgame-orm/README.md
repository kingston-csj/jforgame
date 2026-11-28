### Ⅰ. 简介

- `jforgame-orm` 是专为游戏领域设计、绑定 MySQL 的轻量级 ORM 框架。`jforgame-persist` 保持数据库无关，负责异步调度、合并和重试；需要兼容多种数据库时建议使用 Hibernate / Spring Data JPA。(绑定mysql数据库，不支持其他数据库)
- 游戏领域ORM特性：
  - **单表操作**：每次操作只涉及一张表，无需事务保证一致性
  - **缓存优先**：数据先写入内存缓存，保证响应速度
  - **异步持久化**：定期批量写入数据库，提高性能
  - **最终一致性**：通过其他机制保证数据最终一致性
- 自定义ORM框架特点：
  1. 提供类似Apache DbUtils的API，超轻量级，完美适配游戏服务器ORM特性
  2. 支持多数据源
  3. 支持全量字段更新
  4. 支持ORM属性数据转换 `javax.persistence.AttributeConverter`
  5. 支持自动数据库表创建和字段添加，但不自动删除字段或更改字段类型
  6. 提供多种异步持久化容器

### Ⅱ. DDL策略

框架参考Hibernate的自动建表工具，提供以下DDL策略：

| 策略 | 说明 |
| --- | --- |
| `create` | 每次启动时删除所有现有表，然后根据实体类重新创建表结构 |
| `update` | 启动时根据实体类自动更新表结构（添加字段、索引等，不删除现有字段或表） |
| `validate` | 启动时验证实体类与表结构的一致性，不一致则抛出异常，不做任何修改 |
| `none` | 不做任何操作 |

DDL工具特点：
- 结合 `update` 和 `validate` 策略的优点
- 自动创建表、自动添加字段
- **不删除字段**，避免数据丢失
- 当表字段代码与数据库不一致时给出错误提示

### Ⅲ. 实体状态管理

实体对象拥有多种数据库状态，用于追踪持久化操作：

| 状态 | 说明 |
| --- | --- |
| `NORMAL` | 正常状态，无需持久化 |
| `SAVE` | 普通保存，通过 MySQL upsert 插入或更新 |
| `UPDATE` | 显式更新，只执行 UPDATE |
| `INSERT` | 显式新增，只执行 INSERT，重复键时报错 |
| `DELETE` | 删除状态，准备从数据库物理删除 |
| `DELETED` | 删除完成，当前实例的终态 |

实体生命周期钩子方法：
- `afterLoad()`：加载后执行业务初始化钩子，不维护数据库存在性标记
- `beforeSave()`：提交时准备 SAVE；保留显式操作和删除意图
- `afterSave(executed, hasPending)`：成功后确认实际操作，保留后来提交的保存或删除意图

### Ⅳ. 主要注解

实体类使用JPA标准注解进行映射：

| 注解 | 说明 |
| --- | --- |
| `@Entity` | 标记类为数据库实体 |
| `@Table` | 指定实体对应的表名 |
| `@Id` | 标记字段为主键 |
| `@Column` | 配置字段与数据库列的映射关系 |
| `@Convert` | 指定字段使用的属性转换器 |

### Ⅴ. 属性转换器

框架支持JPA标准的 `AttributeConverter`，用于自定义字段类型转换：

- `ObjectToJsonJpaConverter`：将对象属性转换为JSON字符串存储
  - 如果字段类型既不是基本类型也不是String，默认使用此转换器
  - 支持泛型类型，但建议Map的key使用String类型
- `ObjectToJsonZipJpaConverter`：将对象属性转换为压缩后的JSON字符串存储
- 可自定义转换器实现 `AttributeConverter` 接口

### Ⅵ. 使用示例

#### 1. 实体类定义

```java
@Entity
@Table(name = "player")
public class Player extends BaseEntity<Long> {

    @Id
    private Long id;

    @Column(name = "name")
    private String name;

    @Column(name = "level")
    private int level;

    @Column(name = "gold")
    private long gold;

    // 使用JSON转换器存储复杂对象
    @Convert(converter = ObjectToJsonJpaConverter.class)
    @Column(name = "items")
    private List<ItemData> items;

    @Override
    public Long getId() {
        return id;
    }

    // getter/setter...
}
```

#### 2. 初始化ORM引擎

```java
// 配置ORM属性
OrmProperties properties = new OrmProperties();
properties.setEntityPath("com.game.entity");
properties.setDdlAuto("update");  // 自动更新表结构

// 初始化数据源
DataSource dataSource = new HikariDataSource(config);

// 启动ORM引擎
OrmEngine.run(properties, dataSource);
```

#### 3. 数据操作

```java
OrmTemplate ormTemplate = new OrmTemplate(dataSource);

// 查询实体
Player player = ormTemplate.queryOne("SELECT * FROM player WHERE id = ?", Player.class, 1L);

// 查询列表
List<Player> players = ormTemplate.queryMany("SELECT * FROM player WHERE level > 10", Player.class);

// 普通保存无需判断对象是否已经入库
Player newPlayer = new Player();
newPlayer.setId(100L);
newPlayer.setName("test");
ormTemplate.executeUpsert(newPlayer);

// 已存在则全量更新，包括 null；不存在则插入
player.setLevel(20);
ormTemplate.executeUpsert(player);

// 显式新增（重复键报错）/ 更新 / 删除
ormTemplate.executeInsert(newPlayer);
ormTemplate.executeUpdate(player);
ormTemplate.executeDelete(player);

```

#### 4. 执行任意SQL

```java
// 查询返回Map
Map<String, Object> result = ormTemplate.queryMap("SELECT COUNT(*) as count FROM player");

// 查询返回Map列表
List<Map<String, Object>> results = ormTemplate.queryMapList("SELECT * FROM player WHERE level > 10");

// 执行更新SQL
int affectedRows = ormTemplate.executeUpdate("UPDATE player SET gold = gold + 100 WHERE level > 10");
```

### Ⅶ. 注意事项

1. **主键类型**：主键字段不能是基本类型，只能是包装类型或String类型
2. **实体继承**：所有需要持久化的实体类都应继承 `BaseEntity`
3. **钩子方法**：确保正确调用 `afterLoad()`、`beforeSave()`、`afterSave()` 钩子方法
4. **事务支持**：本框架不支持事务，如需事务请使用其他方案
5. **连接管理**：所有CRUD方法会自动关闭数据库连接，避免在事务环境中使用
### MySQL 保存语义

- `executeUpsert()` 使用参数化 `INSERT ... ON DUPLICATE KEY UPDATE`，更新所有映射的非主键字段，包括 null。复合主键不参与更新；只有主键的表使用无操作赋值。
- MySQL 的任何主键或唯一索引冲突都可能触发更新。有其他业务唯一索引时，必须确认允许该冲突语义；否则使用显式 INSERT / UPDATE。
- 更新分支复用插入分支的字段转换结果，不使用 `REPLACE INTO` 或已弃用的 `VALUES(column)` 语法。
- 返回值遵循 MySQL 影响行数语义，0 也是成功的无变化保存，不能据此判断记录不存在。
- `OrmTemplate` 是底层 SQL 执行器，不调用生命周期钩子；demo 的 `OrmDbStrategy` 通过 persist 容器协调钩子和成功确认。
- 普通 SAVE 后提交 DELETE 会合并为 DELETE，不会按“尚未入库”取消。执行中的 SAVE 完成后仍会执行后续 DELETE。
- upsert 不提供版本检查或跨进程删除保护。同 key 应交给同一持久化容器串行处理，删除完成的实例不能再次保存；旧快照在其他进程保存仍可能重建记录。
- 已移除 `persistent`、`existedInDb()`、`markPersistent()` 和 `autoChangedStatus()`；普通保存使用 `markForSave()` / `beforeSave()`。
