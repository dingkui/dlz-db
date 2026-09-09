# Option 桩点与后续计划

当前注册表以 `StandardOptionPoints.java` 为准，以下 11 个桩点均有真实执行路径。详细契约和后续阶段集中维护在 [Option 专题与插件路线图](../../../../../../../../../docs/8.维护者文档/8.8-Option专题与插件路线图.md)。

## 已接线

| 桩点 | 模式 | 适用操作 | 调用位置 |
|---|---|---|---|
| WherePoint | MERGE | SELECT / UPDATE / DELETE | WrapperBuildUtil.applyWherePoints |
| InsertFieldPoint | MERGE | INSERT | WrapperBuildUtil.completeFields |
| UpdateFieldPoint | MERGE | UPDATE / DELETE 改写 | WrapperBuildUtil.completeFields |
| WriteValidationPoint | CHAIN | INSERT / UPDATE / DELETE | 最终值聚合后；批量全部行在首条 SQL 前检查 |
| AfterExecutionPoint | CHAIN | INSERT / UPDATE / DELETE | 实际单条结果或完整 BatchResult 返回时 |
| InsertNullFieldPoint | SINGLE | INSERT | TableInsert.valuesForBuild |
| UpdateNullFieldPoint | SINGLE | UPDATE | TableUpdate.valuesForBuild |
| DeleteModePoint | SINGLE | DELETE | IExecutorDelete |
| LogicDeleteValuePoint | SINGLE | DELETE | IExecutorDelete 的删除列和值决策 |
| DeletedDataPoint | SINGLE | SELECT | LogicDeleteOption.contributeWhere |
| SelectLockPoint | SINGLE | SELECT | WrapperBuildUtil.buildSql |

批量只支持明确接通的契约，不支持单条 NULL Option 和插件 SQL 表达式。AfterExecutionPoint 是结果校验，不代表事务提交，也不处理单条 SQL 抛错后的回调。

## 尚未接线

历史候选名称仅用于讨论，不是公共 API。避免在此重复维护与专题不同的伪代码签名。

| 候选方向 | 历史名称 | 开始实施前需明确 |
|---|---|---|
| 查询列权限 | SelectFieldPoint | 列集合交集、表达式、别名与 SELECT * |
| 值转换 / 加解密 | InsertValuePoint、UpdateValuePoint、ConditionValuePoint、ReadValuePoint | 与已有映射复用；操作符支持、日志和缓存边界 |
| 执行生命周期 / 可靠审计 | BeforeExecutionPoint、ExecutionErrorPoint、事务完成能力 | 原 SQL 异常、回滚、前后值与可靠投递 |
| 路由 | DataSourceRoutePoint、TableRoutePoint | 事务资源、元数据及缓存身份 |
| 主键 / 参数 / 冲突 | GeneratedKeyPoint、JdbcParameterPoint、InsertConflictPoint | 方言差异及真实重复需求 |
| 查询策略 | PaginationPoint、CountPoint、ConditionSafetyPoint、UpdateSafetyPoint、DeleteSafetyPoint | 保留现有安全保护和语义 |
| 映射 / 构建 | ColumnNamePoint、RowMapperPoint、ResultMapperPoint、SqlBuildPoint | API 边界、类型信息与是否需要如此宽泛的改写能力 |

UpdateFieldPoint 已完成；AfterExecutionPoint 采用新的只读写入结果契约，历史“任意替换结果”的候选签名不适用。乐观锁已经复用 Where、UpdateField、WriteValidation、AfterExecution，不需要另加 OptimisticLockPoint。

新增桩点遵循：确定消费者及语义 → 接通真实执行路径 → 验证 → 注册并公开。字段权限、转换、加密、执行观测、变更审计、路由和查询缓存按专题 P2—P5 在真实需求出现后推进。
