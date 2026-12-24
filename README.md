# Kizuna 经脉时间线

Minecraft 26.2 Fabric 附属：玩家对别人做过的事记进一本账，改掉后面要发生的事。
全世界共用一条时间线：谁会来、哪处会变样，都排在日程上；每记一笔，就去改掉受它影响的那几件。
本仓不认识任何具体的事：有哪些事迹、各有什么后果，由内容附属用 json 登记。

登记写法、规则、入口、存档和配置见 [Wiki](docs/wiki/Home.md)。

原创部分采用 [PolyForm Noncommercial 1.0.0](LICENSE)，第三方依赖见 [许可说明](THIRD_PARTY_NOTICES.md)。

## 构建与测试

装好 JDK 25，把 [Kizuna-Meridian-Mod-Framework](https://github.com/Kizunad/Kizuna-Meridian-Mod-Framework) 和本仓克隆到同一个目录，在本仓目录运行：

```sh
python3 ../Kizuna-Meridian-Mod-Framework/scripts/siblings.py
./gradlew test
```
