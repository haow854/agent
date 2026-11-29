# ADR-0014：工具参数写成 record，Schema 和校验都从字段注解来

- **状态**：已采纳
- **日期**：2026-11-28
- **关联**：F-07、T-062

## 背景

模型传来的工具参数是 JSON，解析出来是不带类型的 `Map<String, Object>`。参数要做三件事：生成发给模型的 JSON Schema、在服务端校验、交给工具时取成 String 或 int。原来的做法是自己写一套 `Param` 声明、网关里手写的类型和范围校验、工具里用 `ToolArgs` 按字符串键取值。网关已经统一校验过、补过默认值，各工具又各自判空、补默认值、夹范围，同一件事写了两遍。

## 备选方案

### 保留 Param 声明，网关交出转好类型的参数，删掉 ToolArgs

- 优点：改动最小，接口不动
- 缺点：Schema 写法和校验仍是自造的一套，工具里仍按字符串键取值

### 不用泛型，工具第一行自己把 Map 转成参数对象

- 优点：`AgentTool` 接口不动
- 缺点：每个工具多一行转换，校验从网关分散到各个工具

### 注解写在工具方法的参数上，启动时扫描、调用时反射

- 优点：工具代码就是普通方法，没有参数类，也没有泛型
- 缺点：要自己写一层反射：从方法参数生成 Schema、按参数名转换和校验、`invoke`

### 每个工具一个参数 record，Schema 和校验都从字段注解来

- 优点：参数有类型；描述、必填、范围、枚举只在 record 上写一次，发给模型的 Schema 和服务端校验都从它来；用的是 Jackson 注解、Bean Validation 和 JSON Schema 生成器这些标准件
- 缺点：`AgentTool` 要按参数类型做成泛型；注解里只能写常量，配置决定的默认值和上限要在工具里补

## 决定

每个工具一个参数 record，写在工具类所在的文件里、类的后面，不加 `public`，比如 `DocumentReadTool.java` 里的 `record DocumentReadArgs`。工具实现 `AgentTool<DocumentReadArgs>`：
- 字段描述用 `@JsonPropertyDescription`；
- 必填和范围用 `@NotBlank`、`@NotNull`、`@Min`、`@Max`；
- 参数名和 Java 写法不同时用 `@JsonProperty`（如 `new`、`max_length`）；
- 枚举用 Java 枚举，取值写在常量的 `@JsonProperty` 上；
- 默认值写在 record 的紧凑构造函数里，同时写进字段描述。

注册表用 victools jsonschema-generator（Jackson 和 Jakarta Validation 两个模块）从 record 生成 Schema，参数按声明顺序列出，不允许多余的参数。网关用 Jackson 把参数转成 record，再用 Hibernate Validator 校验，报错固定用中文：
- 类型对不上时，只说是哪个参数；
- 不合格的调用不执行，报错作为结果交给模型。

## 影响

- 新增工具：一个工具类加同一个文件里的参数 record，不再写 Schema 和校验代码
- record 不跨文件共用：写在别的文件里的顶层类型被其他源文件引用，编译器和 IDE 会提示，所以只有一个文档 ID 参数的几个工具各写一个
- 配置决定的值写不进注解：`document_read` 的 `limit` 默认值和上限来自 `document-read-max-chars`，在工具里夹，上限写进工具描述
- Schema 里没有 `default`，默认值只出现在字段描述里
- 新增依赖 `spring-boot-starter-validation`、`jsonschema-generator`、`jsonschema-module-jackson`、`jsonschema-module-jakarta-validation`。前两个 victools 包原本就随 openai-java 在运行时依赖里，版本跟它一致
- `/api/agent/tools` 只返回名称、说明和是否需要审批，不再返回参数定义
