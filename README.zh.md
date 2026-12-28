# Adapter

[English](README.md) | 中文

> [!WARNING]
> 本 Fork 新增和修改的代码几乎全部由 OpenAI Codex 编写。维护者只提供思路、设计需求并以工程化方式使用 AI，无法完整审查所有代码。介意者请勿使用。

这是 [NeoForge 1.21.1 版 Connector](https://github.com/BlueFunny19/Connector/tree/neoforge/1.21.1) 使用的 Mixin 修补库。它对比原版和打过补丁的 Minecraft 字节码，调整模组的注入点。**玩家无需单独安装。**

## 构建与使用

使用 JDK 21。Windows 下将 `./gradlew` 换成 `gradlew.bat`。

```sh
./gradlew build :core:publishToMavenLocal
```

`build` 会运行 Core 测试和 Minecraft 1.21.1 的 Mixin 专项用例。发布任务将 `org.sinytra.adapter:core:2.0.123-bf.1+1.21.1` 安装到本地 Maven 仓库。使用这个库还需配置 Maven Central、`https://libraries.minecraft.net` 和 `https://maven.fabricmc.net`。

开发 Connector 时，把本分支检出到与 `connector` 平级的 `adapter` 目录，组合构建会直接使用 Core。要扩展转换行为，请使用 [Connector 插件接口](https://github.com/BlueFunny19/Connector/tree/neoforge/1.21.1#transformer-plugins)，不要重复打包 Core。

## 归属与许可

基于 [Sinytra/Adapter](https://github.com/Sinytra/Adapter)，包含其 [Core 修补流程](https://github.com/Sinytra/Adapter/tree/04ba7879960435484bfafaf6fdbff4dfcb7fd395)。采用 [MIT 许可](LICENSE)。
