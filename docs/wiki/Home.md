# 时间线：做过的事改掉后面要发生的事

两样东西，全世界一份：**事迹账**记谁对谁做了什么；**日程**排着后面要发生的事。
记一笔事迹时，当场做两件事：按登记引出新的事，改动已经排着的事。到了日子，把那件事交给登记过的场面去演。

只记牵涉到别人的事。挖矿、吃饭、练功不记。

## 登记一种事迹

`data/<仓>/meridian_timeline/deed/<名>.json`，编号是 `<仓>:<名>`。

```json
{ "kind": "spare", "weight": 2, "covert": false, "tell": "timeline.my_mod.deed.robber_spared" }
```

| 栏 | 意思 |
|---|---|
| `kind` | 大类：`kill` 杀、`hurt` 伤、`save` 救、`spare` 饶、`trade` 买卖、`contest` 比武、`kept` 守约、`broken` 失约、`steal` 偷抢、`neglect` 没管、`amends` 了结、`find` 寻得（世上只有一件的东西出世、易主）、`hunt` 猎获（打到少见的野兽，不算杀人）、`craft` 做成（炼出、打出难得的东西） |
| `weight` | 1 到 3。3 是重的，细目一直留着 |
| `covert` | 要不要看有没有人看见；不写就是当场人人知道 |
| `tell` | 别人说起它时用的语言键；不写就没人说起 |
| `spreads` | 外人知道以后隔几日才有人说起，写 `[最少, 最多]`；不写就是当天 |
| `within` | 离出事的地方多少格以内的人才说起；不写就是到处都说 |

## 登记一件后面的事

`data/<仓>/meridian_timeline/event/<名>.json`。

```json
{
  "scope": "person",
  "scene": "my_mod:robber_return",
  "tone": "hostile",
  "starts": [{ "deed": "my_mod:robber_spared", "after": [3, 5], "cast": "target" }],
  "changed_by": [{ "deed": "my_mod:robber_slain", "same": "target", "do": "cancel" }],
  "lasts": 10
}
```

| 栏 | 意思 |
|---|---|
| `scope` | `person` 冲着玩家，日子按他的在线刻；`place` 冲着一处地方，日子按世界刻 |
| `scene` | 到点交给谁演，代码里用 `Timeline.scene` 登记 |
| `sets`、`radius` | 只有 `place` 能写：到点以后这处变成什么样，管多大一圈（默认 256 格），持续 `lasts` 日 |
| `tone` | `hostile` 带敌意、`kind` 好意、`plain` 不好不坏 |
| `starts` | 哪种事迹引出它；`after` 隔几日；`cast` 来的是当事人 `target`、他的亲友 `kin`，还是不指名 `anyone`；`when` 写 `known` 就等传开才算；`chance` 百分之几 |
| `changed_by` | 哪种事迹（`deed` 或 `kind`）改它；`same` 要对得上当事人 `target`、地方 `place` 还是做事的人 `actor`；`do` 是 `cancel` 取消、`delay` 推迟、`hasten` 提前（这两样写 `days`）、`recast` 换成亲友来、`swap` 换成另一件（写 `swap_to`） |
| `lasts` | 到点以后几日内还能发生 |
| `missed` | 过期了：`drop` 算了、`happen` 照样发生只是没赶上、`swap` 换成 `swap_to` 那件 |
| `deaths` | 这件事里会不会有玩家以外的人死；配置关掉世界死人时不排 |
| `hint` | 发生以前旁人可能怎么提起，语言键 |

写错的（多键、缺键、不认识的场面或事迹、换来换去换回自己）开服时直接报错；玩着的时候 `/reload` 写错，记日志、照旧用原来那套。

## 代码里怎么接

入口都在 `dev.kizuna.meridian.timeline.fabric.Timeline`，只在服务端主线程调。

| 入口 | 用处 |
|---|---|
| `scene(键, 场面)` | 初始化时登记到点怎么演。返回 `DONE` 当场演完、`TAKEN` 接下了、`LATER` 过一分钟再问 |
| `onlineClock(…)` | 初始化时由剧情接上在线刻，只能接一次；没人接时按原版在线时间 |
| `record(服务器, Report)` | 记一件事。编号写「仓/案号/行为」，同一个编号只记一次 |
| `remember(…)` | 旧档抄来的老账：只记下，没有后果 |
| `once(…, 键)` | 只做一回的事做过没有，记进存档 |
| `told(…, 编号)` | 没人知道的事传开了 |
| `settle(…, 编号)` | 赔过、谈妥了，以后没人再提（杀人除外，见配置） |
| `meet`、`died` | 给要再出现的人建小传；他死了，归他本人来的事都取消 |
| `finish`、`handBack` | 接下的那件演完了（可以带上收场那笔事迹）、没演成过会儿再来 |
| `is(…, 样子, 地方)` | 这处眼下是不是这个样子 |
| `talk`、`talkAt` | 人们眼下在说的事；`talkAt` 只要这一处的人会说的 |
| `saying(…, 事迹)` | 说起这件事的那句话，给说话的人直接念 |
| `coming` | 快要冲着他来的事 |
| `deedsOf`、`happenedTo` | 他做过的、冲着他来过的，给江湖纪事用 |

## 寻得：神兵出世和易主

世上只有一件的东西不用自己登记事迹，用 `Finds` 的两个入口：

```java
// 头一回被人拿到。from 是从谁手里：人物键或玩家 UUID；遗迹里取的写 ""。
Finds.emerged(player, Identifier.fromNamespaceAndPath("meridian_forge", "falling_star"), pos, "meridian_story:fei_tingchao");
// 到了另一名玩家手里，买的、捡的、夺的都算。from 是前一位主人的 UUID。
Finds.passed(player, item, pos, previousOwner.toString());
```

- 谁、哪件、在哪、从谁手里都进事迹账。眼下在谁手里由管那件东西的仓记，时间线只记发生过的事。
- 出世同一件只记一次，再报返回 `false`。易主每报一回记一笔，只在主人真换了的时候报。
- 出世隔 2 到 4 日、易主隔 1 到 3 日，1024 格以内的人会说起，说 10 日。不提拿到的人是谁。
- 每件东西有自己的两句，键是 `timeline.meridian_timeline.find_emerged.<仓>.<物品>` 和 `find_passed.<仓>.<物品>`，中英文都要写；没写的用通用的一句，填上物品名。十四把神兵都写了。

## 几道闸

- 两拨带敌意的来人至少隔 2 个在线日；进世界头 2 日不来带敌意的。
- 冲着一名玩家的事最多同时排 12 件，满了丢最轻的坏事。
- 一件事引出的事最多往下 3 层，到了底不再引出带敌意的。
- 同一个人为同一种事已经在来的路上，不再添一趟。

## 存档和老化

主世界一份 `data/meridian_timeline/ledger.dat`。读不出来时原样封存，不拿空账盖掉。登记没了的事原样留着，不执行。

细目留 30 日，过后轻的合成「某人在某处做过几回」的计数，重的留着；每名玩家最多 256 笔细目，其中重的 64 笔。
日程还用得着的不动。

## 配置

`config/meridian-timeline.toml`。`enabled` 整个关掉。三件大方向的选择：

| 键 | 默认 | 意思 |
|---|---|---|
| `world_deaths` | `true` | 玩家没插手时，世上会不会也有人死 |
| `amends_erase_kills` | `false` | 杀过人，赔过以后还会不会有人提 |
| `companions_share` | `false` | 惹祸时在身边的同伴会不会也被找上 |

## 调试指令

`/meridian debug timeline plans`、`deeds <玩家>`、`advance <日数>`（只拨世界刻，不动玩家的在线刻）。
