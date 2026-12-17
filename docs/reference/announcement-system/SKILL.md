---
name: "announcement-system"
description: "公告管理系统规范，支持公告发布、更新日志管理、强制更新控制、服务状态管理。当需要实现公告展示、版本更新通知、服务维护公告时调用。"
---

# 公告管理系统 (Announcement System)

## 概述

公告管理系统是**独立于被控项目**的通用管理工具，运行在**开发者环境**，用于通过 Gitee API 管理 announcement.json 文件。被控项目只需通过 HTTP 读取 Gitee Raw 上的公告数据，无需运行公告管理工具。

**核心定位**：一个公告管理工具可同时管理多个项目的公告数据，实现集中化管理。

> **重要说明**：
> - 公告管理工具是**独立应用**，运行在开发者本地（localhost:3456）
> - 被控项目**不需要**安装或运行公告管理工具
> - 被控项目直接读取 Gitee Raw URL 获取公告数据
>
> **关于 AnnouncementClient**：
> - 以下提供的 `AnnouncementClient` 类是**给其他项目参考的示例代码**
> - 公告管理工具本身**不包含**这个类，被控项目需要自行实现或使用类似逻辑

## 核心职责

1. **多项目管理**：一个工具管理多个项目的公告
2. **公告发布**：发布项目公告、维护通知
3. **更新日志管理**：版本变更记录、功能说明
4. **强制更新控制**：版本兼容性管理、强制更新策略
5. **服务状态管理**：服务启停控制、设备排除列表
6. **下载链接管理**：更新包下载地址维护

## 系统架构

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         项目生命周期管理系统                              │
├─────────────────────┬─────────────────────────┬─────────────────────────┤
│   开发者环境         │      云端存储            │      用户环境            │
├─────────────────────┼─────────────────────────┼─────────────────────────┤
│                     │                         │                         │
│  ┌───────────────┐  │   ┌───────────────┐    │   ┌───────────────┐     │
│  │ 打包构建系统   │  │   │               │    │   │               │     │
│  │ (Build System)│──┼──▶│ announcement  │◄───┼───┤  被控项目      │     │
│  │               │  │   │     .json     │    │   │ (主应用程序)   │     │
│  │ • 生成版本号   │  │   │               │    │   │               │     │
│  │ • 构建更新包   │  │   └───────────────┘    │   │ • 运行服务     │     │
│  │ • 创建.platform│  │           ▲            │   │ • 检查更新     │     │
│  └───────┬───────┘  │           │            │   │ • 执行更新     │     │
│          │          │           │            │   └───────┬───────┘     │
│          ▼          │           │            │           │             │
│  ┌───────────────┐  │           │            │           ▼             │
│  │ 公告管理工具   │  │           │            │   ┌───────────────┐     │
│  │(Announcement │──┘           │            │   │   更新系统     │     │
│  │   Manager)    │              │            │   │ (Update System)│     │
│  │               │   ◄──────────┘            │   │               │     │
│  │ • 多项目管理   │   通过 Gitee API         │   │ • 下载更新包   │     │
│  │ • 发布公告     │   读写 announcement.json │   │ • 替换文件     │     │
│  │ • 管理更新日志 │                           │   │ • 重启服务     │     │
│  └───────────────┘                           │   └───────────────┘     │
│                                              │                         │
└─────────────────────┴─────────────────────────┴─────────────────────────┘
```

**数据流向**：
1. 公告管理工具 → Gitee API → 写入 announcement.json
2. 被控项目 → Gitee Raw URL → 读取 announcement.json

## 快速接入指南

### 被控项目接入（仅需3步）

被控项目**不需要**运行公告管理工具，只需读取 Gitee 上的公告数据：

#### Step 1: 配置 announcement.json 地址

```javascript
// config.js
const ANNOUNCEMENT_CONFIG = {
  // Gitee Raw URL 格式
  url: 'https://gitee.com/{owner}/{repo}/raw/{branch}/{path}/announcement.json',
  
  // 示例
  url: 'https://gitee.com/{owner}/{repo}/raw/{branch}/{path}/announcement.json',
  
  // 缓存时间（毫秒）
  cacheTime: 5 * 60 * 1000 // 5分钟
};
```

#### Step 2: 获取公告数据

```javascript
// announcement-client.js
class AnnouncementClient {
  constructor(config) {
    this.url = config.url;
    this.cache = null;
    this.cacheTime = config.cacheTime || 5 * 60 * 1000;
    this.lastFetch = 0;
  }

  async fetchAnnouncement() {
    const now = Date.now();
    
    // 使用缓存
    if (this.cache && (now - this.lastFetch) < this.cacheTime) {
      return this.cache;
    }
    
    try {
      const response = await fetch(this.url, {
        headers: { 'User-Agent': 'Your-App-Name' }
      });
      
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      
      const data = await response.json();
      this.cache = data;
      this.lastFetch = now;
      
      return data;
    } catch (error) {
      console.error('获取公告失败:', error);
      // 返回缓存数据（即使过期）
      return this.cache;
    }
  }

  // 检查强制更新
  async checkForceUpdate(currentVersion, deviceFingerprint) {
    const data = await this.fetchAnnouncement();
    const changelogs = data['更新日志'] || [];
    
    if (changelogs.length === 0) {
      return { forceUpdate: false, hasNewVersion: false };
    }
    
    // 获取最新版本
    const latest = changelogs[0];
    const isNewer = this.compareVersion(latest.version, currentVersion) > 0;
    const needForceUpdate = isNewer && latest.forceUpdate === true;
    
    // 检查设备是否在排除列表
    const excludedDevices = data.serviceStatus?.excludedDevices || [];
    const isExcluded = deviceFingerprint && 
      excludedDevices.some(d => d.fingerprint === deviceFingerprint);
    
    return {
      forceUpdate: needForceUpdate && !isExcluded,
      hasNewVersion: isNewer,
      currentVersion,
      version: latest.version,
      date: latest.date,
      changes: latest.changes,
      message: latest.updateMessage,
      quarkUrl: latest.quarkUrl,
      baiduUrl: latest.baiduUrl,
      isExcluded
    };
  }

  // 版本比较
  compareVersion(v1, v2) {
    const ver1 = v1.replace(/^v/i, '').split('.').map(Number);
    const ver2 = v2.replace(/^v/i, '').split('.').map(Number);
    
    const maxLen = Math.max(ver1.length, ver2.length);
    
    for (let i = 0; i < maxLen; i++) {
      const num1 = ver1[i] || 0;
      const num2 = ver2[i] || 0;
      
      if (num1 > num2) return 1;
      if (num1 < num2) return -1;
    }
    
    return 0;
  }
}

module.exports = { AnnouncementClient };
```

#### Step 3: 在应用启动时检查更新

```javascript
// app.js
const { AnnouncementClient } = require('./announcement-client');

const announcementClient = new AnnouncementClient({
  url: 'https://gitee.com/{owner}/{repo}/raw/{branch}/{path}/announcement.json',
  cacheTime: 5 * 60 * 1000
});

async function onAppStart() {
  const currentVersion = require('./package.json').version;
  const fingerprint = getDeviceFingerprint(); // 见下方实现
  
  const updateInfo = await announcementClient.checkForceUpdate(
    currentVersion, 
    fingerprint
  );
  
  if (updateInfo.forceUpdate) {
    // 显示强制更新弹窗
    showForceUpdateDialog(updateInfo);
  } else if (updateInfo.hasNewVersion) {
    // 显示可选更新提示
    showOptionalUpdateDialog(updateInfo);
  }
}

// 设备指纹生成
function getDeviceFingerprint() {
  const os = require('os');
  const crypto = require('crypto');
  
  const data = [
    os.hostname(),
    os.userInfo().username,
    os.platform(),
    os.arch()
  ].join('|');
  
  return crypto.createHash('md5').update(data).digest('hex');
}
```

### 开发者配置公告管理工具

#### 添加新项目到公告管理工具

1. 启动公告管理工具：`npm start` (http://localhost:3456)
2. 在 Web 界面点击"添加项目"
3. 填写项目配置：

```json
{
  "id": "your-project-id",
  "name": "Your Project Name",
  "owner": "your-gitee-username",
  "repo": "your-repo-name",
  "announcementPath": "Your-Project/announcement.json",
  "docsPath": "Your-Project/docs",
  "branch": "master",
  "token": "your-gitee-token"
}
```

4. 点击"初始化仓库"创建初始文件

## announcement.json 规范

### 默认数据结构

```json
{
  "version": "1.0.0",
  "lastUpdated": "2026-01-15T10:30:00.000Z",
  "公告": [],
  "更新日志": [],
  "serviceStatus": {
    "enabled": true,
    "disabledAt": null,
    "disabledBy": null,
    "message": "服务维护中，请稍后再试",
    "excludedDevices": []
  }
}
```

### 字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `version` | string | 数据格式版本 |
| `lastUpdated` | string | 最后更新时间（ISO 8601 格式） |
| `公告` | array | 公告列表 |
| `更新日志` | array | 版本更新记录列表 |
| `serviceStatus` | object | 服务状态配置 |

### 公告条目结构

```json
{
  "id": "announcement-001",
  "title": "重要通知",
  "content": "系统将于今晚维护",
  "type": "warning",
  "publishTime": "2026-01-15T08:00:00Z",
  "expireTime": "2026-01-16T08:00:00Z"
}
```

### 更新日志条目结构

**基础字段（必填）：**
```json
{
  "version": "v1.2.3",
  "date": "2026-01-15",
  "forceUpdate": false,
  "forceShow": false,
  "changes": {
    "新增": ["功能A", "功能B"],
    "修复": ["问题C", "问题D"],
    "优化": ["性能E", "体验F"]
  }
}
```

**强制更新时的扩展字段（可选）：**
当 `forceUpdate` 为 `true` 时，会自动添加以下字段：
```json
{
  "quarkUrl": "https://example.com/quark",
  "baiduUrl": "https://example.com/baidu",
  "updateMessage": "为了保证项目稳定与安全，请更新到最新版本以继续使用本项目。"
}
```

### 服务状态结构

```json
{
  "enabled": true,
  "disabledAt": null,
  "disabledBy": null,
  "message": "服务维护中，请稍后再试",
  "excludedDevices": [
    {
      "fingerprint": "device-hash-xxx",
      "hostname": "user-pc",
      "username": "admin",
      "platform": "win32",
      "note": "测试设备",
      "addedAt": "2026-01-15T10:00:00Z"
    }
  ]
}
```

## 公告管理工具 API

公告管理工具提供以下 REST API（运行在 localhost:3456）：

### 项目管理

| 端点 | 方法 | 说明 |
|------|------|------|
| `/api/projects` | GET | 获取所有项目列表 |
| `/api/projects` | POST | 添加新项目 |
| `/api/projects/:id` | DELETE | 删除项目 |
| `/api/project/current` | GET | 获取当前项目信息 |
| `/api/project/switch` | POST | 切换当前项目 |
| `/api/projects/:id/token` | PUT | 更新项目 Token |
| `/api/projects/:id/init-repo` | POST | 初始化仓库文件 |

### 公告管理

| 端点 | 方法 | 说明 |
|------|------|------|
| `/api/data` | GET | 获取公告数据（从 Gitee） |
| `/api/data` | POST | 保存公告数据（到 Gitee） |
| `/api/announcements` | GET | 获取公告数据（别名） |
| `/api/announcements` | POST | 保存公告数据（别名） |
| `/api/announcements/refresh` | POST | 刷新缓存 |

### 更新日志

| 端点 | 方法 | 说明 |
|------|------|------|
| `/api/changelogs` | POST | 直接创建更新日志（不走草稿） |
| `/api/changelogs/drafts` | GET | 获取草稿列表 |
| `/api/changelogs/drafts` | POST | 创建草稿 |
| `/api/changelogs/drafts/:version` | PUT | 更新草稿 |
| `/api/changelogs/drafts/:version` | DELETE | 删除草稿 |
| `/api/changelogs/upload` | POST | 上传草稿到 Gitee |
| `/api/changelogs/:version` | DELETE | 删除已发布的日志 |

### 服务状态

| 端点 | 方法 | 说明 |
|------|------|------|
| `/api/service-status` | GET | 获取服务状态 |
| `/api/service-status` | POST | 更新服务状态 |
| `/api/excluded-devices` | GET | 获取排除设备列表 |
| `/api/excluded-devices` | POST | 添加排除设备 |
| `/api/excluded-devices/:fingerprint` | DELETE | 移除排除设备 |

### 配置

| 端点 | 方法 | 说明 |
|------|------|------|
| `/api/config` | GET | 获取当前项目配置状态 |

## 与打包构建系统的集成

### 发布新版本流程

```
构建完成
    │
    ▼
┌─────────────────┐
│ 生成变更内容     │
│ (changes对象)   │
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│ 在公告管理工具   │
│ 创建更新日志条目 │
│ - version       │
│ - date          │
│ - changes       │
│ - downloadUrls  │
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│ 上传到 Gitee    │
│ announcement.json│
└─────────────────┘
```

### 版本号同步

```javascript
// 从 package.json 读取版本号
const currentVersion = require('./package.json').version;

// 在公告管理工具中发布时确保版本号一致
// 版本号会自动添加 v 前缀（如 1.2.3 → v1.2.3）
```

## 与更新系统的集成

### 强制更新触发

```javascript
// 客户端启动时检查
async function onAppStart() {
  const currentVersion = getCurrentVersion();
  const fingerprint = getDeviceFingerprint();
  
  const updateInfo = await announcementClient.checkForceUpdate(
    currentVersion, 
    fingerprint
  );
  
  if (updateInfo.forceUpdate) {
    // 显示强制更新弹窗
    showForceUpdateDialog(updateInfo);
  } else if (updateInfo.hasNewVersion) {
    // 显示可选更新提示
    showOptionalUpdateDialog(updateInfo);
  }
}
```

## 最佳实践

1. **缓存策略**：公告数据应缓存 5-10 分钟，避免频繁请求 Gitee
2. **版本格式**：统一使用带 v 前缀的版本号（如 v1.2.3）
3. **强制更新**：谨慎使用，仅在重大 bug 或安全问题时启用
4. **灰度发布**：利用 excludedDevices 实现灰度更新
5. **错误处理**：读取失败时使用缓存数据，确保应用可用性

## 关联技能

- **project-build-system**: 获取构建版本号和变更内容
- **update-system**: 提供更新检查和下载触发

## 注意事项

1. Gitee Token 需要妥善保管，建议使用环境变量
2. announcement.json 应设置为公开读取（被控项目无需 Token）
3. 强制更新消息应清晰说明更新原因
4. 定期检查 excludedDevices 列表，清理过期设备
5. 更新日志应按时间倒序排列，最新版本在前
