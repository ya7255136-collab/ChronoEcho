# ChronoEcho 多人服务器与 Dedicated Server 部署说明

## 1. 环境要求

- Minecraft 1.20.1 + Forge 47.x（开发与测试使用 Forge 47.2.0）
- Java 17（测试使用 Temurin 17.0.21.1）
- 客户端与服务器安装**同一版本**的 `chronoecho-0.1.0.jar`

## 2. 安装

1. 服务器：把 JAR 放入专用服务器的 `mods/` 目录（与其它 Forge 模组一起）。
2. 客户端：同样放入客户端实例的 `mods/` 目录。
3. 第一次启动后生成 `<服务器根>/world/serverconfig/chronoecho-server.toml`。
4. 需要时修改配置并重启（或按 Forge 配置重载方式）。

注意：
- Mod 使用客户端/服务端分离：`@Mod.EventBusSubscriber(value = Dist.CLIENT)` 与 Mixin 的 `client` 列表保证服务端不加载渲染/相机类；已在 Dedicated Server 启动日志中检查过无客户端类加载错误。
- 服务端侧 Mixin（方块变化、容器变化）在专用服务器上加载；客户端 Mixin（相机）只在客户端加载。

## 3. 服务端权威

- 真实事件捕获、历史落盘、快照、归档、容量管理、权限校验、同步观影状态全部在服务器完成。
- 客户端只发起请求（历史窗口、快照、核心操作、同步房间操作）并渲染；服务器校验权限、区域存在性、请求频率，并只发送被授权区域的数据。
- 客户端无法通过构造请求读取不存在/未授权的区域。
- 推荐对服务器世界目录（尤其 `world/data/chronoecho*`）做定期备份。

## 4. 配置说明（chronoecho-server.toml）

| 键 | 默认 | 说明 |
| --- | --- | --- |
| storage.maxStorageMb | 512 | 历史数据最大占用（MB） |
| storage.autoCleanup | true | 超限时自动清理最旧未锁定分段 |
| storage.storageCheckIntervalTicks | 200 | 容量检查间隔 |
| recording.snapshotIntervalTicks | 6000 | 自动快照间隔（5 分钟） |
| recording.entitySampleIntervalTicks | 4 | 实体位置采样间隔 |
| recording.itemSampleIntervalTicks | 8 | 物品实体采样间隔 |
| recording.regionRadiusDefault | 16 | 新区域默认半径 |
| recording.regionRadiusMax | 64 | 区域最大半径（扩展器受此限制） |
| permissions.playerCanManageRegions | true | 普通玩家能否管理区域/记录状态 |
| permissions.playerCanViewHistory | true | 普通玩家能否查看历史/使用终端 |
| permissions.playerCanJoinSyncRooms | true | 普通玩家能否使用同步观影 |
| network.historyRequestsPerWindow | 20 | 每玩家请求限流次数 |
| network.historyRequestWindowTicks | 200 | 限流窗口 |

若希望严格限制普通玩家（例如只读历史），把对应 `permissions.*` 设为 `false`，只保留 OP 或通过服务器权限管理放行。

## 5. 数据与运维

数据目录（相对服务器世界目录）：

```
<world>/data/chronoecho_regions.dat
<world>/data/chronoecho/streams/<dim>/seg_XXXXXXXX.che
<world>/data/chronoecho/regions/region_<id>/snapshots/snap_<gameTime>.chs
<world>/data/chronoecho/archives/<region>/<name>/
<world>/data/chronoecho/quarantine/
```

- **备份**：停机时复制 `data/chronoecho_regions.dat` 与 `data/chronoecho/` 整个目录。
- **恢复**：把备份放回原路径后启动；启动时 `StorageRecovery` 会检查未封口的分段并修复/隔离，`quarantine/` 中为无法恢复的坏段（不会自动删除）。
- **容量**：达到 `maxStorageMb` 后自动清理最旧未锁定分段；仍超限时记录 `STORAGE_ERROR` 并写 `COVERAGE_GAP` 事件，日志给出 ERROR。释放空间后可用 `/chronoecho start <id>` 恢复记录（默认不会自动恢复）。
- **锁定片段**：用 `chronoecho lock` 保护重要历史区间，自动清理会跳过与锁定相交的分段。
- **检查日志**：`logs/latest.log` 中搜索 `ChronoEcho`；启动时可见 `Recovered unsealed segment ... -> N records`。

## 6. 已知 Dedicated Server 注意点

- 记录需要区域所在区块被服务器正常加载；未加载区块不记录，覆盖区间会形成缺口。
- 记录不依赖任何玩家在线；玩家离开不影响区域继续记录（只要区块仍加载）。
- 服务器停止时，记录中的区域会写 `SERVER_OFFLINE` 覆盖区间；重启后若状态仍为 `RECORDING` 会自动继续。
- 客户端渲染类（回放界面、镜头、历史方块/幽灵渲染、粒子特效）只在客户端运行，服务端不执行。

## 7. 快捷验证步骤

通过控制台或 RCON 执行（OP 权限）：

```
/chronoecho list
/chronoecho status 1
/chronoecho history 1
/chronoecho snapshots 1
/chronoecho coverage 1
/chronoecho storage
```

多客户端联调清单（尚未自动实测，见 KNOWN_ISSUES）：

1. 两个客户端连接同一服务器，分别打开同一区域的回放界面，验证独立时间轴互不影响。
2. 一个客户端创建同步房间，另一个加入，验证房主播放/暂停/跳转/速度同步、成员镜头独立。
3. 用非 OP 账号验证权限配置（默认全允许；设为 false 时应被拒绝）。
4. 记录中强制结束服务器进程后重启，确认恢复日志与历史可读。
