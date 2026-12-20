# 抖音推流（推荐）机制全景分析

> 说明：本文中“客户端侧”的类名、接口路径、字段名来自对抖音 40.7.0 base.apk 的 smali 静态分析（可核查）；“服务端侧”的推荐流程属于公开资料与行业通用架构的归纳，抖音服务端实现并未随 APK 下发，具体权重和模型细节不可见，也不代表官方公开文档。文末标注了本模块（hkDouyin）能观测到的环节。

---

## 1. 一句话总览

抖音的“推流”= **客户端不断请求推荐接口 → 服务端实时排序出下一批作品 → 客户端曝光并上报用户行为 → 服务端更新用户画像与视频特征 → 下一批更准** 的闭环。

```mermaid
flowchart LR
    subgraph C["📱 客户端（抖音 App）"]
        UI["推荐流 UI<br/>上下滑 / 下拉刷新"] --> API["Feed API 请求<br/>/aweme/v1/feed/ 或 /aweme/v2/feed/"]
        API --> NET["网络层<br/>bytedance-retrofit2 → NetX → TTNet/Cronet"]
        NET --> RESP["FeedItemList 响应<br/>aweme_list / has_more / cursor / log_pb.impr_id"]
        RESP --> UI
        UI --> EXP["曝光埋点<br/>impr_id + aweme_id"]
        UI --> ACT["行为事件<br/>播放/完播/点赞/评论/转发/关注/不感兴趣/划走"]
        EXP --> RPT["埋点上报通道"]
        ACT --> RPT
    end

    subgraph S["☁️ 服务端推荐引擎"]
        REQ["接入层<br/>解析参数/画像/场景"] --> RECALL["召回<br/>多路召回（关注、同城、热门、协同过滤、兴趣标签、向量检索、新内容冷启动池…）"]
        RECALL --> COARSE["粗排<br/>轻量模型打底分、截断"]
        COARSE --> FINE["精排<br/>多目标模型：完播/点赞/评论/转发/关注/时长预测"]
        FINE --> RERANK["重排/混排<br/>多样性打散、去重、广告/直播/电商插入、生态调控、疲劳度"]
        RERANK --> RESP_S["组装响应<br/>aweme_list + recommend_info + log_pb.impr_id"]
    end

    RPT --> PROFILE["实时特征/画像更新<br/>兴趣、活跃、消费偏好"]
    PROFILE --> REQ
    RESP_S --> RESP
    REQ -. 请求参数 .-> API
```

---

## 2. 客户端视角：一次“推流”请求发生了什么

### 2.1 端到端调用链（40.7.0 可观测部分）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户
    participant UI as 推荐流 UI
    participant VM as Feed 业务层
    participant R as bytedance-retrofit2 (SsHttpCall)
    participant N as NetX / NetworkPartner
    participant T as TTNet / Cronet
    participant S as 推荐服务端

    U->>UI: 打开抖音 / 上滑到批量末尾 / 下拉刷新
    UI->>VM: 触发拉取（pull_type、refresh_index、count…）
    VM->>R: 调用 Feed API 接口（@GET /aweme/v1/feed/ 或 /aweme/v2/feed/）
    R->>R: 组装 Request（公共参数 + 签名 + 风控参数）
    R->>N: RealInterceptorChain 依次经过拦截器
    N->>N: NetworkPartner 处理器：ApiFeedTimeHandler 等（识别 feed 路径）
    N->>T: 发起网络请求（Cronet）
    T->>S: HTTPS /aweme/v2/feed/?count=…&refresh_index=…&pull_type=…
    S-->>T: 200 JSON { aweme_list, has_more, cursor, log_pb, status_code, … }
    T-->>N: 响应回调（含原始 body）
    N-->>R: SsResponse
    R-->>VM: 解析为 FeedItemList
    VM-->>UI: 渲染作品、预加载下一个视频
    U->>UI: 播放/完播/点赞/评论/转发/关注/不感兴趣/快速划走
    UI->>S: 异步埋点上报（曝光 impr_id、播放时长、互动事件）
```

### 2.2 关键接口与参数（客户端可见）

| 项 | 内容 |
|---|---|
| 推荐流接口 | `/aweme/v1/feed/`、`/aweme/v2/feed/`（`ApiFeedTimeHandler` 两者都识别，新版更可能走 v2） |
| 常见请求参数 | `count`（期望条数）、`refresh_index`（刷新轮次）、`pull_type`（加载类型：上滑加载/下拉刷新）、`type`/`video_type`、`filter_warn`（过滤提示）、`is_non_personalized`（非个性化开关）、`max_cursor`/`min_cursor`、`insert_ids`（插播/指定作品）、`aweme_ids`、`ad_personalization` 等 |
| 公共/风控参数 | 设备信息、网络、地域、版本、签名与风控字段（由公共参数拦截器与安全 SDK 注入） |
| 响应模型 | `com.ss.android.ugc.aweme.feed.model.FeedItemList` |
| 响应关键字段 | `items`（JSON `aweme_list`）、`hasMore`（JSON `has_more`）、`cursor`、`status_code`、`logPb.imprId`（JSON `log_pb.impr_id`，本次曝光的追踪 ID）、`extraInfo`、`filterInfos`、`invalidItemCount`、`enableReRank`、`appendCache`、`serverTime` 等 |
| 作品关键字段 | `aweme_id`、`desc`、`aweme_type`、`is_ads`、`is_aigc_media`、`author.nickname`、`video.duration`、`recommend_info`（推荐理由/来源，如“你可能感兴趣”）、`create_time`、`statistics` 等 |

### 2.3 客户端在推流闭环里的职责

```mermaid
flowchart TB
    A["Feed 请求参数<br/>pull_type / refresh_index / count / cursor"] --> B["接收 aweme_list 并预加载"]
    B --> C["曝光：带上 log_pb.impr_id 上报"]
    B --> D["播放行为：开始播放、播放时长、完播、循环播放、快划/慢划"]
    B --> E["互动行为：点赞、评论、收藏、转发、关注、进入主页"]
    B --> F["负反馈：不感兴趣、举报、减少推荐、长按不感兴趣"]
    C --> G["服务端实时特征"]
    D --> G
    E --> G
    F --> G
    G --> H["更新用户画像/视频实时热度"]
    H --> I["下一批 feed 排序结果变化"]
```

---

## 3. 服务端视角：推荐引擎的典型分层架构

> 以下为公开资料与行业通用推荐系统架构归纳，抖音服务端具体模型、特征与权重未在 APK 中出现，无法从客户端验证。

```mermaid
flowchart TB
    subgraph IN["输入"]
        U1["用户画像<br/>基础属性、长期兴趣、短期行为序列、活跃时段"]
        V1["内容池<br/>视频特征：类目/标签/作者/音乐/时长/画面质量/文本语义/向量"]
        C1["上下文<br/>场景、网络、时间、地域、刷新动作、会话内已看"]
    end

    subgraph ENGINE["推荐引擎"]
        direction TB
        R1["多路召回"] --> R2["粗排（轻量模型，百→几十）"] --> R3["精排（多目标预估，几十→个位数）"] --> R4["重排/混排（多样性、去重、广告/直播混入、疲劳控制、生态调控）"]
        R1 --- R1a["关注 / 朋友 / 同城"]
        R1 --- R1b["兴趣标签 / 协同过滤 / 向量检索"]
        R1 --- R1c["热门 / 飙升 / 热点"]
        R1 --- R1d["新内容冷启动池 / 探索流量"]
        R3 --- R3a["目标：完播概率、点赞率、评论率、转发率、关注率、负反馈率、播放时长"]
        R4 --- R4a["保证：多样性、新鲜度、作者打散、不重复"]
    end

    subgraph OUT["输出与反馈"]
        O1["组装 aweme_list<br/>（带 recommend_info / log_pb / 混入的广告）"]
        O2["曝光与行为回流<br/>impr_id 归因 → 样本与实时特征"]
    end

    U1 --> R1
    V1 --> R1
    C1 --> R1
    R4 --> O1 --> O2 --> U1
```

### 3.1 推荐链路各阶段作用

| 阶段 | 作用 | 通俗理解 |
|---|---|---|
| 多路召回 | 从海量内容里快速选出几百条候选（关注、同城、兴趣、热门、协同过滤、向量召回、冷启动池等） | 先广撒网 |
| 粗排 | 用轻量模型给候选打初分并截断 | 快速筛掉明显不合适的 |
| 精排 | 多目标模型预估完播、点赞、评论、转发、关注、负反馈等概率，加权融合打分 | 真正决定“谁排前面” |
| 重排/混排 | 打散同作者/同类目、去重、控制多样性、插入广告/直播/电商、控制曝光疲劳 | 让结果不单调、兼顾商业化与生态 |
| 冷启动/探索 | 新作品先进小流量池试探；新用户用基础特征+热门内容探索兴趣 | 给新人机会，也试探你的口味 |

### 3.2 评分直觉（非官方公式）

```
综合分 ≈ w1·P(完播) + w2·P(点赞) + w3·P(评论) + w4·P(转发) + w5·P(关注)
        + w6·E(播放时长) − w7·P(负反馈) − w8·疲劳度惩罚 + 商业化加权(广告位)
```
权重与模型参数由服务端下发/迭代，客户端不可见，且随场景（推荐/关注/同城/搜索/详情页）和实验分组变化。

---

## 4. 流量池晋级模型（作品视角）

```mermaid
flowchart LR
    A["发布作品"] --> B["审核/质量与合规过滤<br/>（搬运、水印、违规、低质直接限流）"]
    B --> C["初始流量池<br/>几百播放"]
    C --> D{"核心指标达标？<br/>完播率 / 点赞率 / 评论率<br/>转发率 / 关注转化 / 负反馈"}
    D -- 达标 --> E["二级流量池<br/>数千~数万"]
    D -- 不达标 --> X["停止推荐"]
    E --> F{"指标继续达标？"}
    F -- 达标 --> G["三级流量池<br/>十万~百万"]
    F -- 不达标 --> X
    G --> H["更大流量池 / 热门 / 站外分发"]
    H --> I["长尾推荐：按兴趣标签持续分发"]
```

决定晋级的常见信号按重要性大致为：**完播率（尤其前 3–5 秒留存）> 互动率（点赞/评论/转发/收藏）> 关注转化/主页访问 > 负反馈率（不感兴趣/划走/举报）**；同时受**账号垂直度**（系统能否准确给你的内容打标签）、**时效性**（热点窗口）、**粉丝触达**（关注页/朋友页分流）影响。

---

## 5. 数据回流与特征更新

```mermaid
flowchart LR
    subgraph CLIENT["客户端埋点"]
        P1["曝光事件<br/>impr_id + aweme_id + 位置"]
        P2["播放事件<br/>play / play_done / 播放时长 / 完播"]
        P3["互动事件<br/>digg / comment / share / collect / follow"]
        P4["负反馈<br/>dislike / 不感兴趣 / 举报 / 快速划走"]
    end
    P1 --> RPT["上报链路（独立于 feed 接口）"]
    P2 --> RPT
    P3 --> RPT
    P4 --> RPT
    RPT --> RT["实时流计算<br/>（曝光归因、实时 CTR/完播、视频热度）"]
    RT --> FEAT["在线特征存储"]
    RT --> SAMPLE["离线训练样本"]
    SAMPLE --> MODEL["模型训练与更新"]
    MODEL --> SERVE["在线排序服务"]
    FEAT --> SERVE
```

要点：
- `log_pb.impr_id` 是每次 feed 响应的追踪 ID，曝光与行为上报会带上它做归因；
- 你的完播、停留、互动、负反馈会很快影响后续几批推荐（短期兴趣），长期行为沉淀为长期兴趣画像；
- 模型有离线训练 + 在线实时特征，具体更新频率与延迟属服务端内部实现。

---

## 6. 客户端请求流水线（40.7.0 smali 分析）

```mermaid
flowchart TB
    subgraph APP["抖音 App 进程（com.ss.android.ugc.aweme）"]
        F1["Feed 推荐流业务层<br/>触发 /aweme/v1/feed/ 或 /aweme/v2/feed/"]
        F2["bytedance-retrofit2<br/>SsHttpCall.execute / enqueue"]
        F3["SsHttpCall.getResponseWithInterceptorChain()"]
        F4["RealInterceptorChain.proceed(Request)<br/>公共参数拦截器 / 签名 / 风控 / 业务拦截器"]
        F5["NetworkPartnerGroup$PartnerInterceptor.intercept()<br/>NetX 处理器：ApiFeedTimeHandler（识别 v1/v2 feed）、QssCampaignHandler、AlogRecordHandler …"]
        F6["NetX / TTNet / Cronet 引擎"]
        F7["SsResponse → Converter → FeedItemList"]
        F1 --> F2 --> F3 --> F4 --> F5 --> F6
        F6 --> F5 --> F4 --> F3 --> F7 --> F1
    end
    F6 <-->|"HTTPS"| SRV["推荐服务端"]

    subgraph HK["hkDouyin 模块可插桩点（Xposed）"]
        H1["FeedMonitorHook #1<br/>SsHttpCall.getResponseWithInterceptorChain() after"]
        H2["FeedMonitorHook #2<br/>PartnerInterceptor.intercept(Chain) after"]
        H3["读取 request.getUrl()/getUri() + SsResponse.raw().getBody()"]
        H4["ConfigProvider.pushFeedRecord → FeedMonitorStore → FeedMonitorActivity"]
        H1 --> H3 --> H4
        H2 --> H3
    end
    F3 -. hook .-> H1
    F5 -. hook .-> H2
```

### 6.1 本模块能观测到什么、观测不到什么

| 能观测（客户端可见） | 观测不到（服务端内部） |
|---|---|
| 每次推荐请求的 URL、查询参数（`count`/`refresh_index`/`pull_type`/`type`…），部分风控/签名参数可能被加密或混淆 | 召回了几路、每路召回了什么 |
| 服务端实际返回的 `aweme_list` 顺序、总数、`has_more`、`cursor` | 粗排/精排模型分数与权重 |
| 每条作品的 `aweme_id`、`aweme_type`、`desc`、作者、时长、`is_ads`、`is_aigc_media`、`recommend_info`、`create_time` | 推荐理由的真实归因、实验分组与参数 |
| 本次曝光的 `log_pb.impr_id`、`extraInfo`、`filterInfos`、`invalidItemCount` | 别人账号收到的推荐、你的行为上报是否成功及服务端实时画像 |
| 你上报的曝光/互动事件（可自行 hook 埋点接口继续挖掘） | 未来批次会推什么（只能事后观察） |

### 6.2 用推流分析界面能做的分析
- **推荐理由分布**：`recommend_info` 里“关注的人/可能感兴趣/热门/同城/朋友赞过”等占比，判断当前流量来源
- **内容结构**：`aweme_type` 分布、广告 `is_ads` 占比、AIGC 占比、单批中同一作者出现次数（打散程度）
- **请求节奏**：`pull_type` / `refresh_index` / `count` 与实际返回条数的关系，理解一次上滑加载多少候选
- **账号定位**：连续多批作品的主题/作者/类目分布，推断系统把你归入的人群与内容池
- **创作复盘**：发布作品后观察它在推荐流里的出现频次与位置变化，结合实际完播/互动数据反推晋级情况

---

## 7. 常见误区与边界

1. **“推流”不是客户端能改的参数**：客户端只能上报行为与请求参数，排序结果由服务端决定；任何声称改本地参数就能精确控流的说法都不可靠。
2. **玄学时间点影响有限**：发布时间影响初始在线人数与竞争环境，但内容指标才是晋级主因。
3. **删除/隐藏作品不会重置账号标签**：账号垂直度靠持续内容建立。
4. **广告与商业化内容是混排结果**：`is_ads` 与 `recommend_info` 能帮助区分自然推荐和商业插入。
5. **本模块的采集仅用于本地观测**：不修改请求/响应，不上传任何数据到第三方。

---

## 8. 相关代码索引

- 采集 hook：`app/src/main/java/com/boxiaolanya2008/douyin/xposed/FeedMonitorHook.kt`
- 跨进程上报：`app/src/main/java/com/boxiaolanya2008/douyin/config/ConfigProvider.kt`（`pushFeedRecord` / `getFeedRecords` / `clearFeedRecords`）
- 本地存储：`app/src/main/java/com/boxiaolanya2008/douyin/config/FeedMonitorStore.kt`
- 展示界面：`app/src/main/java/com/boxiaolanya2008/douyin/FeedMonitorActivity.kt`
- smali 分析记录：`docs/ANALYSIS.md` 第 12 节
