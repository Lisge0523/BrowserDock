/**
 * M1 账户·项目·权限 模块自留地。
 * 归属：注册登录、JWT 鉴权、项目设置、项目级数据隔离（契约 C1）。
 * 边界：只放 M1 自己的 Controller / Service / Entity / Repository；
 *       跨模块调用走 packages/contracts 单一真源，不直接依赖其他 m* 包的内部类。
 * 注意：本文件仅用于占位和声明边界，认领人可直接在此包下新建自己的类。
 */
package com.minibrowser.server.m1;
