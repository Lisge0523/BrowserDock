/**
 * M6 评测中心 + Profile 模块自留地。
 * 归属：测试集接入、成绩/成本/失败分布、报告导出（契约 C6）；
 *       Profile 认证/检查/复用（契约 C5）。
 * 边界：开发与正式结果分库存放；不用厂商自有 Judge 结果冒充第三方成绩；
 *       报告须披露模型版本、Prompt、任务集版本、失效任务规则。
 *       Profile 明文登录状态永不出本模块，对外只给 profileId / storageRef。
 * 注意：本文件仅用于占位和声明边界，认领人可直接在此包下新建自己的类。
 */
package com.minibrowser.server.m6;
