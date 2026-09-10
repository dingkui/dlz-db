# 更新日志

本文记录 DLZ-DB 对使用者有影响的版本变化。当前只维护中文版本；提交级历史请查看 Git 记录和发行标签。

## 8.0.1（待发布）

### 移除或替代

- 删除全部 `@Deprecated` 兼容入口：`SqlBuildInterceptor`、`LogicDeleteInterceptor`、`DbConfig.plugin(SqlBuildInterceptor)`、`DbPlugin.registerInterceptor(...)` 与三参数 `DbPlugin.effectiveOptions(...)`、`DbPojo.add/save`、`DlzDbProperties.tableCacheTime` 及 `FieldContribution` 旧双参数构造器。迁移方式见 [v7 升级到 v8](./docs/7.版本迁移/7.2-v7升级到v8.md)。

## 8.0.0（待发布）

8.0 建立新的稳定 API 基线。后续 `8.0.x` 版本以兼容修复和功能新增为主，不随意删除公共 API、修改既有签名或收窄可见性。SPI 与实现包的承诺范围见 [API、SPI 与实现边界](./docs/6.参考手册/6.4-API-SPI与实现边界.md)。

### 新增

- 增加 `DbOptionPlugin` 注册契约，以及逻辑删除、多租户、数据权限、审计字段、乐观锁的业务接口和标准 Option；支持手动注册与 Spring/Solon Bean 自动安装。接入见 [业务插件指南](./docs/3.使用指南/3.10-默认Option与业务插件.md)。
- 接通更新字段贡献、最终写入校验和执行后结果桩点；分页、内部改写和批量共用本次业务规则快照。默认集合初始化后冻结。
- 乐观锁首版限单主键等值普通更新与可选插入初值；规则适用的批量及删除路径明确拒绝，不回写实体版本。
- 增加 `DB.table` 按表名执行的直接 CRUD，包括按主键查询、更新和删除。
- 增加 `DB.config` 配置入口，统一公开入口为 `DB.pojo/table/jdbc/sql/batch/ds/tx/config`。
- 增加动态数据源连接测试能力。
- 增加 Spring Boot Starter、Solon Plugin 和示例工程的统一聚合验证。

### 调整

- 恢复单条写入 sql: 的数据库函数、嵌套表达式及序列表达式能力；表达式不再经过 Bean 命名转换，保留名称、引号与字符串内容。仅拒绝空表达式和多语句，SQL 语法交由数据库校验，原有批量及标准插件的值约束保持不变。

- 统一字段身份为去双引号、反引号后的小写键，修复引号字段绕过校验及大小写字段被忽略的问题；元数据实际名称独立保留。显式输入按最后写法执行，默认 Bean/Lambda 映射和框架补值采用元数据名称，单条与批量共享匹配规则。插件值与来源快照也使用规范化键。

- 修复条件拼接全局替换 AND/OR 导致字符串、带引号标识符及注释被改写的问题；连接词只在节点边界处理，兼容旧前缀节点并跳过空条件组。

- 修复大写元数据下租户写入校验、主键排除和乐观锁读取的字段大小写不一致；统一单条、Pojo 与批量的字段覆盖、审计及逻辑删除补值比较，同字段保留首次位置，最后一次同时覆盖执行名称和值。

- 修复 Option 普通条件列大小写比较不一致导致逻辑删除重复过滤、乐观锁误拒绝大写主键的问题；生成 SQL 的标识符保持原命名策略。
- 内置 CRUD 常量 Option 反序列化后恢复单例身份，沿用原序列化版本号；业务插件和任意 Wrapper 不因此获得序列化承诺。
- 明确 supports 的参与语义、has 的相等判断、NULL 删除标记与注册表共享范围。默认项优先级、删除保护及 sql: 表达式能力保持原约定。
- 默认 Option 合并内部移除无效 tableName 参数，旧三参数入口保留并标记废弃。
- 单条 SET 按字段首次加入的顺序生成 SQL，同列重复赋值只覆盖值；Table、Pojo 预览与恢复均保留该顺序。依赖赋值次序的表达式应按生成顺序核对，表达式执行语义仍由数据库决定。

- Wrapper API 统一使用 `selectWrapper`、`insertWrapper`、`updateWrapper` 和 `deleteWrapper` 命名。
- `DB.pojo` 与 `DB.table` 的直接 CRUD 立即执行；Wrapper 写操作继续以 `.execute()` 终止。
- 发行库模块保持 Java 8 兼容，包含 Spring Boot 3 Demo 的完整聚合构建使用 JDK 17 或更高版本。
- 日志调用位置由框架写入 MDC，最终显示形式由应用日志 pattern 和控制台决定。

### 移除或替代

- 旧 `SqlBuildInterceptor.supplyOptions` 动态供给已移除，旧自定义实现需迁移；内置旧逻辑删除类名保留注册期适配。默认集合不支持运行中追加或清空。
- 移除线程逻辑删除开关；`ignoreLogicDelete` 改为当前 Wrapper 选项，`PojoDelete.physical()` 临时覆盖并恢复。
- 批量字段补齐不再覆盖显式历史标记或修改输入对象；Table 显式 NULL 不恢复为 0。原生/预设 SQL 显式携带无法执行的结构化策略时拒绝。
- 修复 SQLite 复合主键仅识别第一列的问题。

- 移除 `DbJdbc.insert/update/delete`，统一使用 `DB.jdbc.execute(...)`。
- 移除 `DbSql.insert/update/delete`，统一使用 `DB.sql.execute(...)`。
- 移除接受条件 Bean 的旧 `DbPojo.select(...)`、`selectWrapper(...)` 和 `deleteWrapper(...)` 重载，改用类型入口与条件链。
- 不再把 `com.dlz.db.internal` 下的实现类型作为用户可依赖 API。

### 升级

从 7.x 升级时应通过编译错误和回归测试逐项处理包名、自动配置和 Wrapper 签名变化，详见 [v7 升级到 v8](./docs/7.版本迁移/7.2-v7升级到v8.md)。
