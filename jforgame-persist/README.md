# 异步数据持久化模块 (jforgame-persist)

## 概述

该模块提供了一套基于队列的异步数据持久化机制，支持高吞吐、低延迟的数据落库场景（如游戏玩家数据存档等）。

## 核心组件

### 容器 (Container)

| 类 | 描述 | 适用场景 |
|---|---|---|
| `QueueContainer` | 基于 `BlockingQueue` 的 FIFO 持久化容器 | 通用异步持久化，单线程消费 |
| `DelayContainer` | 带延迟时间的持久化容器 | 非实时数据（如玩家离线后延迟存档） |
| `CronContainer` | 基于 Quartz Cron 表达式的定时持久化容器 | 周期性批量持久化 |
| `PersistContainerGroup` | 容器组（分片），使用 `ShardingStrategy` 路由到多个子容器 | 高并发场景，多线程并行持久化 |

### 策略 (Strategy)

| 类/接口 | 描述 |
|---|---|
| `SavingStrategy` | 持久化策略接口，定义 `doSave(Entity, PersistOperation)` 行为 |
| `ShardingStrategy` | 分片策略接口，定义实体路由规则 |
| `HashShardingStrategy` | 基于实体 ID 的 Hash 分片实现 |

### 死信机制 (Dead Letter)

| 类 | 描述 |
|---|---|
| `DeadLetterQueue` | 死信管理类，包含重试计数、死信存储、监听器通知等。作为容器的**可选参数**，允许为 `null`（`null` 时退化为无限重试） |
| `DeadLetter` | 死信数据结构，存储失败任务的实体引用及元信息，不复制实体快照 |
| `DeadLetterListener` | 死信回调接口，用于接收死信事件反馈（告警、监控等） |

---

## 任务合并与完成确认

本模块不绑定数据库，也不生成 SQL；SAVE 的具体实现由 `SavingStrategy` 决定，可接入 JDBC、JPA、MongoDB 等。MySQL upsert 属于 `jforgame-orm` 的实现。

三个容器共用内部协调器，每个 key 分别保留已领取任务（`inFlight`）和未领取请求（`pending`）。提交时捕获操作，领取后执行数据库 I/O；执行期间的新请求只进入 pending。成功后按任务引用确认实际执行的操作，再处理后续请求，避免把执行期间出现的 DELETE 一并确认。

### 合并规则

合并仅针对尚未领取的 pending：

| 原操作 | 新请求 | 结果 |
| --- | --- | --- |
| SAVE | SAVE / UPDATE / DELETE | 使用最新实体引用，执行新操作；SAVE 后 DELETE 必须执行删除 |
| UPDATE | UPDATE / DELETE | 使用最新实体引用，执行新操作 |
| INSERT | SAVE / INSERT / UPDATE | 使用最新实体引用，仍执行 INSERT |
| INSERT | DELETE | 取消未领取的 INSERT，无需执行 SQL |
| DELETE | DELETE | 保留删除意图 |
| DELETE | SAVE / INSERT / UPDATE | 拒绝，删除完成前不能复活 |
| SAVE / UPDATE | INSERT | 拒绝，不能覆盖已有数据库生命周期 |

INSERT 已领取后，再次提交 INSERT 转为后续 UPDATE，提交 DELETE 则保留后续 DELETE；原 INSERT 失败时仍须先重试成功。同 key 不支持删除与重建交错执行，`DELETED` 实例保持终态，新实例须在上一次删除完成后再提交。未提交过 INSERT 的新实体直接删除时，按普通 DELETE 处理。

### 调度与并发

- `QueueContainer` 立即调度；`DelayContainer` 保留首次等待请求的截止时间，新提交不会无限延长等待；`CronContainer` 在触发时使已有任务就绪。
- 单个容器串行执行，人工死信重放也不能与同 key 的任务并发。容器组可分片并行，同 key 必须稳定路由到同一容器。
- 执行期间收到的新请求，在下一次合适的调度机会处理。

### SavingStrategy 与 ORM 适配

`SavingStrategy` 的唯一抽象方法为 `doSave(Entity, PersistOperation)`，只执行捕获的操作。简单策略使用双参数 lambda，原单参数策略需迁移。两个默认钩子用于操作捕获和完成确认，均不能进行 I/O：

- `beforeSave(Entity)`：提交时捕获操作，默认返回 `SAVE`；具有 INSERT / UPDATE / DELETE 生命周期的策略需自行适配。
- `afterSave(Entity, PersistOperation, boolean hasPending)`：成功后确认已执行操作，并根据是否存在后续请求处理实体状态。

示例 `OrmDbStrategy` 将普通保存映射为 SAVE，由 MySQL ORM 执行 upsert，无需 persistent 标志。提交时在实体同步区间调用 `beforeSave()` 并读取状态，成功后只确认实际执行的操作。显式 INSERT / UPDATE 仍受支持；只有明确的未领取 INSERT 才能在删除时取消。

任务强引用原实体，不复制快照；ORM 统一更新全部映射字段，不维护字段变更集合。业务修改后必须显式调用 `receive()`。字段由实际 SQL 构造过程读取，可能包含提交后的修改，调用方需通过线程归属或参数提取协议保证所需的跨字段一致性。

### 重试、死信与关停边界

- 失败保留原任务及 pending，前置任务成功后才执行后续请求；达到死信阈值后暂停普通调度，继续提交只合并 pending。
- 容器托管的死信通过 `reprocess(key, strategy)` 使用原容器策略重试原操作；传入策略仅用于非容器托管的旧式死信。同 key 并发重放会被拒绝，死信中的实体引用始终指向失败任务。
- 关停停止接收、加速等待任务，并由原工作线程处理在途和后续请求，最多等待 30 秒。失败或超时保留未完成任务并记录日志；内存保留不代表进程退出后可恢复，容器关闭后不能继续重放。
- `size()` 包含在途、待处理和死信责任；`DelayContainer.shutdownScheduler()` 只关闭并刷完当前容器，不关闭全局共享定时器。

SQL 超时可能发生在数据库已提交之后，INSERT 重试需由数据库或适配层保证幂等或核对结果。本模块不提供 exactly-once 或多进程并发写保护。

## 死信队列 (Dead Letter Queue) 机制

### 设计背景

当实体持久化失败（例如数据库字段类型不匹配、SQL 语法错误等），如果一直无限制地重试，不仅毫无意义，还会占用线程资源、污染日志。受消息中间件（MQ）的死信队列设计启发，本模块引入了 `DeadLetterQueue` 机制。

### 核心流程图

```
业务层
┌─────────────────────────────────────────────┐
│  container.receive(entity)                  │
└─────────────────────────────────────────────┘
                    │
                    ▼
┌─────────────────────────────────────────────┐
│  key 是否在死信队列?                         │
└─────────────────────────────────────────────┘
           │YES                          │NO
           ▼                             ▼
┌───────────────────────┐   ┌───────────────────────────────┐
│ 保留失败任务及后续请求 │   │ 正常入队，等待工作线程消费     │
│ (不重新入队)           │   └───────────────────────────────┘
└───────────────────────┘                             │
                                                     ▼
                                             ┌───────────────────────┐
                                             │ savingStrategy.doSave  │
                                             └───────────────────────┘
                                                       │
                                              ┌────────┴────────┐
                                              ▼                 ▼
                                          成功               异常
                                              │                 │
                                              ▼                 ▼
                                  ┌──────────────┐   ┌───────────────────────┐
                                  │ 重置重试计数  │   │ handleSaveFailure     │
                                  └──────────────┘   └───────────────────────┘
                                                           │
                                                           ▼
                                                  ┌─────────────────────────┐
                                                  │ 重试次数 < maxRetryCount?│
                                                  └─────────────────────────┘
                                                           │YES              │NO
                                                           ▼                 ▼
                                          ┌────────────────────┐   ┌───────────────────────┐
                                          │ 重试计数+1，重新入队│   │ 移入死信队列          │
                                          └────────────────────┘   └───────────────────────┘
                                                                                   │
                                                                                   ▼
                                                                       ┌───────────────────────┐
                                                                       │ 通知 DeadLetterListener│
                                                                       └───────────────────────┘
                                                                                   │
                                                                                   ▼
                                                                       ┌───────────────────────┐
                                                                       │ 等待人工干预           │
                                                                       └───────────────────────┘
                                                                                   │
                                                        ┌──────────────────────────┼──────────────────────────┐
                                                        ▼                          ▼                          ▼
                                              ┌───────────────────┐    ┌───────────────────┐    ┌───────────────────┐
                                              │ 修复根因          │    │ dlq.batchReprocess│    │ dlq.reset          │
                                              │ dlq.reprocess     │    │ 批量恢复所有死信   │    │ 清空所有死信和状态 │
                                              └───────────────────┘    └───────────────────┘    └───────────────────┘
                                                        │                          │                          │
                                                        ▼                          ▼                          ▼
                                              ┌───────────────────────────────────────────────────────────┐
                                              │              重新持久化                                   │
                                              └───────────────────────────────────────────────────────────┘
                                                                                   │
                                                                         ┌────────┴────────┐
                                                                         ▼                 ▼
                                                                     成功               失败
                                                                         │                 │
                                                                         ▼                 ▼
                                                            ┌──────────────────────┐   ┌───────────────────────┐
                                                            │ 从死信移除，恢复成功 │   │ 放回死信，重试计数+1  │
                                                            └──────────────────────┘   └───────────────────────┘
```

## 快速开始

### 1. 基本用法 (无死信)

```java
SavingStrategy strategy = new OrmDbStrategy();
QueueContainer container = new QueueContainer("player", strategy);

// 业务逻辑中
container.receive(playerEntity);
```

### 2. 启用死信机制

```java
// 创建死信管理器，设置最大重试次数为 3
DeadLetterQueue dlq = new DeadLetterQueue(3);

// 注册监听器（开发者反馈入口）
dlq.addListener(new DeadLetterListener() {
    @Override
    public void onDeadLetter(DeadLetter deadLetter) {
        // 发送告警
        log.error("[DLQ] 实体持久化失败: key={}, class={}, retries={}, error={}",
            deadLetter.getKey(),
            deadLetter.getEntityClassName(),
            deadLetter.getRetryCount(),
            deadLetter.getLastErrorMessage());
        alertService.alert("数据库持久化异常", deadLetter);
    }

    @Override
    public void onDeadLetterReprocessed(DeadLetter deadLetter, boolean success) {
        // 重试结果通知
    }
});

// 创建带死信的容器
QueueContainer container = new QueueContainer("player", strategy, dlq);
```

### 3. 死信恢复

```java
// 查看当前死信
List<DeadLetter> deadLetters = dlq.getDeadLetters();
log.info("当前死信数量: {}", deadLetters.size());

// 单个恢复
boolean success = dlq.reprocess("PlayerEnt@1001", strategy);

// 批量恢复
DeadLetterQueue.BatchReprocessResult result = dlq.batchReprocess(strategy);
log.info("批量恢复结果: {}", result);
// BatchReprocessResult{total=5, success=4, fail=1, failedKeys=[PlayerEnt@999]}

// 清空所有死信 (谨慎使用)
dlq.reset();
```

### 4. 使用分片容器组

```java
DeadLetterQueue dlq = new DeadLetterQueue(3);

// 使用默认的 HashShardingStrategy
PersistContainerGroup group = PersistContainerGroup.<PlayerEnt>builder()
    .name("player-group")
    .savingStrategy(strategy)
    .workers(4)
    .deadLetterQueue(dlq)
    .build();

```

---

## 最佳实践

1. **合理设置重试次数**：建议 `maxRetryCount` 在 3-5 之间，既能抵御瞬时故障，又能快速发现持久性错误。
2. **注册 DeadLetterListener**：通过告警系统（钉钉、邮件等）及时通知开发人员。
3. **定期巡检**：在运维后台展示死信列表，便于快速发现和处理问题。
4. **批量恢复**：根因修复后，优先使用 `batchReprocess()` 一次性恢复所有积压数据。
5. **后续请求**：容器死信保留原失败任务，业务侧继续 `receive()` 只更新后续 pending。人工 `reprocess(key, strategy)` 通过所属容器重试原操作，成功后再调度后续请求；传入策略用于非容器托管的死信。
6. **动态调整**：通过 `setMaxRetryCount()` 在特殊时期临时调整重试次数。
