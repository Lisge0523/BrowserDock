package com.minibrowser.server.m6.profile;

/**
 * C5 登录态档案的状态。
 * 与契约 ProfileMeta.status 的四个值一一对应。
 */
public enum ProfileStatus {
    UNVERIFIED,
    VALID,
    EXPIRED,
    LOGGED_OUT
}
