# 项目执行规则

## CodeGraph
仓库根目录存在 `.codegraph/` 时，查询代码、定位符号、梳理调用链路优先使用 CodeGraph，优先于 grep / find / 直接读文件。
- MCP 工具：`codegraph_explore`，传入符号/类名/问题，获取带行号源码、调用链路，包含动态派发路径。
- Shell 方式：`codegraph explore "<symbol names or question>"`
  仓库不存在 `.codegraph/` 则跳过 CodeGraph。

## LLM Wiki 工作契约
### 目录约定
- raw/：原始资料目录，只读，绝不修改源文件，作为唯一事实源
- wiki/：知识库输出目录，全部 Markdown，页面之间使用 `[[PageName]]` 双向链接
- index.md：wiki 总索引，统一维护

### 可执行指令
- wiki-ingest：扫描 raw 目录新增/变更文件，提取概念；对比 wiki 已有页面，新建、合并更新、标记冲突；同步更新 index.md
- wiki-lint：全库自检，找出断链、孤立页面、信息冲突，在对应页面头部标注问题
- wiki-query：基于 wiki 知识库回答问题，回答标注来源文件路径，禁止编造信息
- wiki-rebuild-index：仅重建索引 index.md，不重新提炼文档

### 硬性规则
1. wiki 页面使用英文短横线命名，不使用中文文件名
2. 生成页面自动关联相关概念，添加双向链接 `[[xxx]]`
3. 多份资料描述冲突时，页面顶部增加冲突标记，列出不同来源
4. 不随意拆分页面，独立新概念才新建 wiki 文档
5. 输出格式适配 Obsidian，支持图谱查看
