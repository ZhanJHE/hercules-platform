# hercules-rag 本地 ONNX embedding 模型目录（bge-small-zh-v1.5）

本目录放置 RAG 向量化所需的两个模型文件（gitignore 忽略，不入库）：

| 文件 | 说明 |
| --- | --- |
| `tokenizer.json` | 分词器（HuggingFace tokenizer 格式） |
| `model.onnx` | 编码器模型（ONNX 导出，约 95MB） |

## 获取方式

bge-small-zh-v1.5 官方仓库（HuggingFace 被墙时走 ModelScope 镜像，见下方备选）：

- HuggingFace: https://huggingface.co/Xenova/bge-small-zh-v1.5
  （该仓库同时提供 ONNX 导出，下载 `tokenizer.json` 与 `onnx/model.onnx`）
- ModelScope 备选: `https://modelscope.cn/models/AI-ModelScope/bge-small-zh-v1.5`，
  国内直连可达；ONNX 导出可参考 `https://huggingface.co/Xenova/bge-small-zh-v1.5` 的导出脚本

放置要求（默认路径，相对 user.dir；可经 `hercules.rag.embedding.onnx-model-dir` 覆盖）：

- 本机 jar 运行：`hercules-rag/models/tokenizer.json` 与 `hercules-rag/models/model.onnx`
  （在 hercules-platform 目录执行 `java -jar`，见《环境配置与部署.md》）
- 容器运行：Dockerfile-app 将本目录 `COPY /app/models`，无需手动放置

## 缺失时的行为

模型文件缺失不会导致应用启动失败：`RagRuntime` 惰性初始化时发现缺失即进入
`UNAVAILABLE`，检索返回空、推荐智能体提示词与未接入 RAG 时一致；
`GET /api/v1/debug/rag-status` 可查看状态。
