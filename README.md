# Adapter

English | [中文](README.zh.md)

> [!WARNING]
> OpenAI Codex wrote almost all code added or changed in this fork. The maintainer provides ideas, designs requirements and manages the AI-assisted engineering process, but cannot review all of the code. If you are uncomfortable with this, do not use this fork.

[Connector for NeoForge 26.3](https://github.com/XiaoNetwork-Astral/Connector/tree/neoforge/26.3) includes Adapter Core to adjust Fabric Mixin injections for patched Minecraft classes. **Do not install Adapter as a mod.**

## Build and use

Use JDK 25 and a full checkout of this branch. On Windows, replace `./gradlew` with `gradlew.bat`.

```sh
./gradlew build :core:publishToMavenLocal -Dmaven.repo.local=/absolute/path/to/maven
```

`build` runs the Core tests and Minecraft 26.3 Mixin fixtures. The publish task installs `org.sinytra.adapter:core:2.0.123-bf.1+26.3` in the specified repository. Pass the same `-Dmaven.repo.local` path to the Connector build. For custom transformations use the [Connector plugin API](https://github.com/XiaoNetwork-Astral/Connector/tree/neoforge/26.3#transformer-plugins) rather than bundling another copy of Core.

## Credits and license

Based on [Sinytra/Adapter](https://github.com/Sinytra/Adapter/tree/04ba7879960435484bfafaf6fdbff4dfcb7fd395). Maintained by [BlueFunny](https://github.com/BlueFunny19) with OpenAI Codex. [MIT](LICENSE).
