# Adapter

English | [中文](README.zh.md)

> [!WARNING]
> OpenAI Codex wrote almost all code added or changed in this fork. The maintainer provides ideas, designs requirements and manages the AI-assisted engineering process, but cannot review all of the code. If you are uncomfortable with this, do not use this fork.

This is the Mixin patching library used by [Connector for NeoForge 1.21.1](https://github.com/BlueFunny19/Connector/tree/neoforge/1.21.1). It compares vanilla and patched Minecraft bytecode to adjust injections. **Players do not install it separately.**

## Build and use

Use JDK 21. On Windows, replace `./gradlew` with `gradlew.bat`.

```sh
./gradlew build :core:publishToMavenLocal
```

`build` runs the Core tests and the Minecraft 1.21.1 mixin fixtures. The publish task installs `org.sinytra.adapter:core:2.0.123-bf.1+1.21.1` in your local Maven repository. Consumers need Maven Central, `https://libraries.minecraft.net` and `https://maven.fabricmc.net` as well.

For Connector development, check out this branch as `adapter` next to `connector`. The composite build uses Core directly. For custom transformations use the [Connector plugin API](https://github.com/BlueFunny19/Connector/tree/neoforge/1.21.1#transformer-plugins); do not bundle a second copy of Core.

## Credits and license

Based on [Sinytra/Adapter](https://github.com/Sinytra/Adapter), including [the Core patch pipeline](https://github.com/Sinytra/Adapter/tree/04ba7879960435484bfafaf6fdbff4dfcb7fd395). [MIT](LICENSE).
