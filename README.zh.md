# Adapter

[English](README.md) | 中文

> [!WARNING]
> 本分支新增和修改的代码几乎全部由 OpenAI Codex 编写。维护者只提供思路、设计需求并负责工程化使用 AI，无法完整审查所有代码。介意请勿使用。

[NeoForge 26.3 版 Connector](https://github.com/XiaoNetwork-Astral/Connector/tree/neoforge/26.3) 已内置 Adapter Core，用于适配 NeoForge 修改过的 Minecraft 类上的 Fabric Mixin 注入。**不要把 Adapter 单独装进 mods。**

## 构建与使用

需要 JDK 25 和本分支的完整 Git 历史。Windows 下将 `./gradlew` 换成 `gradlew.bat`。

```sh
./gradlew build :core:publishToMavenLocal -Dmaven.repo.local=/absolute/path/to/maven
```

`build` 运行 Core 测试和 Minecraft 26.3 的 Mixin 测试。发布任务将 `org.sinytra.adapter:core:2.0.123-bf.1+26.3` 安装到指定仓库。构建 Connector 时传入相同的 `-Dmaven.repo.local` 路径。编写自定义转换规则时请使用 [Connector 插件 API](https://github.com/XiaoNetwork-Astral/Connector/tree/neoforge/26.3#transformer-plugins)，不要重复打包 Core。

## 归属与许可

基于 [Sinytra/Adapter](https://github.com/Sinytra/Adapter/tree/04ba7879960435484bfafaf6fdbff4dfcb7fd395)。由 [BlueFunny](https://github.com/BlueFunny19) 与 OpenAI Codex 维护。[MIT 许可证](LICENSE)。
