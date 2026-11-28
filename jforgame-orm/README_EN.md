### Ⅰ. Introduction

This module targets MySQL. `jforgame-persist` remains database independent and handles scheduling, coalescing and retries. Use Hibernate / Spring Data JPA when database portability is required.

- `jforgame-orm` is a lightweight ORM framework designed specifically for the game domain
- Game domain ORM characteristics:
  - **Single table operations**: Each operation involves only one table, no transaction needed for consistency guarantee
  - **Cache first**: Data is first written to memory cache to ensure response speed
  - **Async persistence**: Periodically batch write to database to improve performance
  - **Eventual consistency**: Ensure data eventual consistency through other mechanisms
- Custom ORM framework features:
  1. Provides API similar to Apache DbUtils, super lightweight, perfectly adapted to ORM characteristics of game servers
  2. Supports multiple data sources
  3. Supports full field update
  4. Supports ORM attribute data conversion `javax.persistence.AttributeConverter`
  5. Supports automatic database schema table creation and field addition, but will not automatically delete fields or change field types
  6. Provides multiple async persistence containers

### Ⅱ. DDL Strategies

The framework references Hibernate's automatic table creation tool and provides the following DDL strategies:

| Strategy | Description |
| --- | --- |
| `create` | Drop all existing tables on every startup, then recreate table structure based on entity classes |
| `update` | Auto update table structure based on entity classes on startup (add fields, indexes, etc., do not delete existing fields or tables) |
| `validate` | Validate consistency between entity classes and table structure on startup, throw exception if inconsistent, do not modify anything |
| `none` | Do nothing |

DDL tool features:
- Combines the advantages of `update` and `validate` strategies
- Auto create tables, auto add fields
- **Do not delete fields**, to avoid data loss
- Give error when table field code is inconsistent with database

### Ⅲ. Entity State Management

Entity objects have various database states for tracking persistence operations:

| State | Description |
| --- | --- |
| `NORMAL` | Normal state, no need to persist |
| `SAVE` | Default save through MySQL upsert |
| `UPDATE` | Explicit UPDATE only |
| `INSERT` | Explicit INSERT only; duplicate keys fail |
| `DELETE` | Pending physical deletion |
| `DELETED` | Deletion complete; terminal for this instance |

Entity lifecycle hook methods:
- `afterLoad()`: Runs business initialization after loading; no row-existence flag is maintained
- `beforeSave()`: Prepares SAVE while preserving explicit operations and deletion intent
- `afterSave(executed, hasPending)`: Acknowledges the successful operation while retaining later requests

### Ⅳ. Main Annotations

Entity classes use JPA standard annotations for mapping:

| Annotation | Description |
| --- | --- |
| `@Entity` | Marks class as database entity |
| `@Table` | Specifies table name for the entity |
| `@Id` | Marks field as primary key |
| `@Column` | Configures mapping between field and database column |
| `@Convert` | Specifies attribute converter for the field |

### Ⅴ. Attribute Converters

The framework supports JPA standard `AttributeConverter` for custom field type conversion:

- `ObjectToJsonJpaConverter`: Converts object properties to JSON string for storage
  - If field type is neither primitive nor String, this converter is used by default
  - Supports generic types, but recommends using String for Map keys
- `ObjectToJsonZipJpaConverter`: Converts object properties to compressed JSON string for storage
- Custom converters can be implemented by `AttributeConverter` interface

### Ⅵ. Usage Examples

#### 1. Entity Class Definition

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

    // Use JSON converter to store complex objects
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

#### 2. Initialize ORM Engine

```java
// Configure ORM properties
OrmProperties properties = new OrmProperties();
properties.setEntityPath("com.game.entity");
properties.setDdlAuto("update");  // Auto update table structure

// Initialize data source
DataSource dataSource = new HikariDataSource(config);

// Start ORM engine
OrmEngine.run(properties, dataSource);
```

#### 3. Data Operations

```java
OrmTemplate ormTemplate = new OrmTemplate(dataSource);

// Query entity
Player player = ormTemplate.queryOne("SELECT * FROM player WHERE id = ?", Player.class, 1L);

// Query list
List<Player> players = ormTemplate.queryMany("SELECT * FROM player WHERE level > 10", Player.class);

// Save without inferring whether a row already exists
Player newPlayer = new Player();
newPlayer.setId(100L);
newPlayer.setName("test");
ormTemplate.executeUpsert(newPlayer);

// Full save, including null values
player.setLevel(20);
ormTemplate.executeUpsert(player);

// Strict insert / update / delete
ormTemplate.executeInsert(newPlayer);
ormTemplate.executeUpdate(player);
ormTemplate.executeDelete(player);

```

#### 4. Execute Arbitrary SQL

```java
// Query returning Map
Map<String, Object> result = ormTemplate.queryMap("SELECT COUNT(*) as count FROM player");

// Query returning Map list
List<Map<String, Object>> results = ormTemplate.queryMapList("SELECT * FROM player WHERE level > 10");

// Execute update SQL
int affectedRows = ormTemplate.executeUpdate("UPDATE player SET gold = gold + 100 WHERE level > 10");
```

### Ⅶ. Notes

1. **Primary key type**: Primary key field cannot be primitive type, must be wrapper type or String type
2. **Entity inheritance**: All entity classes that need to be persisted should inherit `BaseEntity`
3. **Hook methods**: Ensure correct calling of `afterLoad()`, `beforeSave()`, `afterSave()` hook methods
4. **Transaction support**: This framework does not support transactions, use other solutions if needed
5. **Connection management**: All CRUD methods will automatically close database connections, avoid using in transaction environments
### MySQL save semantics

- `executeUpsert()` uses parameterized `INSERT ... ON DUPLICATE KEY UPDATE`. All mapped non-primary-key fields are updated, including nulls. Composite primary keys are excluded; key-only tables use a no-op assignment.
- Any PRIMARY KEY or UNIQUE index conflict may trigger an update. Use explicit INSERT / UPDATE when that behavior is unsuitable for business unique keys.
- The update clause reuses the converted insert values, without `REPLACE INTO` or deprecated `VALUES(column)` syntax. Zero affected rows is a successful no-op save.
- `OrmTemplate` executes SQL without lifecycle callbacks. The demo's `OrmDbStrategy` integrates callbacks with persist coordination.
- Pending SAVE followed by DELETE becomes DELETE; it is never cancelled as an assumed new insert. An in-flight SAVE completes before the subsequent DELETE.
- Upsert does not provide optimistic locking or cross-process deletion protection. Route a key through one container; old snapshots saved elsewhere may recreate deleted rows.
- Removed `persistent`, `existedInDb()`, `markPersistent()` and `autoChangedStatus()`. Use `markForSave()` / `beforeSave()` for ordinary saves.
