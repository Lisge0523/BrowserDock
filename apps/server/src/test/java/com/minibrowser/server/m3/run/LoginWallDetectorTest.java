package com.minibrowser.server.m3.run;

import com.minibrowser.server.m3.client.NodeInfo;
import com.minibrowser.server.m3.client.ObservationInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 登录墙判定纯单元测试：改密语境不误报，退出登录导航不作为否定证据，同源约束不变。 */
class LoginWallDetectorTest {
    private static final String SITE = "https://example.com";

    private static NodeInfo node(String role, String name, boolean enabled) {
        return node(role, name, null, enabled);
    }

    private static NodeInfo node(String role, String name, String value, boolean enabled) {
        String tag = "password".equalsIgnoreCase(role) || "textbox".equalsIgnoreCase(role)
                ? "input"
                : "button".equalsIgnoreCase(role) ? "button" : "a";
        return new NodeInfo(0, role, name, value, tag, null, enabled, false, true);
    }

    private static NodeInfo password(String name) {
        return node("password", name, true);
    }

    private static ObservationInfo page(String url, String title, String visibleText, NodeInfo... nodes) {
        return new ObservationInfo("obs", "AGENT", 1, url, title, null, null, List.of(nodes),
                nodes.length, false, null, 1L, visibleText, false,
                visibleText == null ? null : visibleText.length());
    }

    private static boolean detected(ObservationInfo page) {
        return LoginWallDetector.detected(SITE, page);
    }

    @Test
    void securityTitleOrPathDoesNotHideSameOriginReauthentication() {
        for (String path : List.of("/login", "/account/security")) {
            assertThat(detected(page(SITE + path, "Sign In | Account Security",
                    "Your session has expired. Please sign in again.",
                    password("Password"), node("button", "Sign in", true)))).as(path).isTrue();
        }
        assertThat(detected(page(SITE + "/account/security", "账号安全", "登录状态已过期",
                password("密码"), node("button", "登录", true)))).isTrue();
    }

    @Test
    void securityPageWithNewPasswordOrOnlyNavigationLoginIsNotAChallenge() {
        assertThat(detected(page(SITE + "/account/security", "登录 - 账号安全", "请重新登录",
                password("新密码"), node("button", "登录", true)))).isFalse();
        assertThat(detected(page(SITE + "/account/security", "Account Security", "Sign in again",
                node("button", "Sign in", true)))).isFalse();
    }

    @Test
    void changeLoginPasswordFormWithOldAndNewPasswordIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/account/security", "修改登录密码",
                "修改登录密码 为保障账号安全，请定期更换密码。 旧密码 新密码 确认密码",
                password("旧密码"), password("新密码"), password("确认密码"),
                node("button", "确认修改", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void changePasswordTitleWithSubmitButtonMatchingLoginWordIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/settings", "修改密码",
                "原密码 新密码 确认新密码",
                password("原密码"), password("新密码"), password("确认新密码"),
                node("button", "修改并重新登录", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void resetPasswordFormIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/reset-password?token=abc", "重置密码",
                "请输入新密码完成重置",
                password("新密码"), password("确认密码"),
                node("button", "重置密码", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void accountSecurityPageWithChangePasswordEntryIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/account/security", "账号安全",
                "登录密码 安全设置 修改登录密码 退出登录",
                node("link", "修改登录密码", true), node("button", "退出登录", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void englishChangePasswordPageIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/settings/password", "Change Password",
                "Change your password. Current password. New password. Confirm password.",
                password("Current password"), password("New password"), password("Confirm password"),
                node("button", "Update password", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void englishResetPasswordPageIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/account/reset-password", "Reset your password",
                "Enter a new password to reset your account password.",
                password("New password"), password("Confirm password"),
                node("button", "Reset password", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void realLoginPageWithEnabledLogoutNavigationIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "登录",
                "账号登录 欢迎回来 忘记密码？ 退出登录 注销",
                node("link", "退出登录", true), node("link", "注销", true),
                node("textbox", "账号", true), password("密码"), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void realLoginPageWithLogoutButtonAndPasswordOnlyIsStillALoginWall() {
        // “退出登录”按钮不能作为否定证据，也不能被当作登录提交按钮；标题“登录”+密码框已足够。
        ObservationInfo page = page("https://example.com/signin", "Sign in",
                "Sign in to your account. Sign out",
                password("Password"), node("button", "退出登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void logoutPageItselfIsNotALoginWall() {
        ObservationInfo logout = page("https://example.com/logout-confirm", "注销登录",
                "您已退出登录，感谢使用。",
                password("密码"), node("button", "注销登录", true));
        ObservationInfo signOut = page("https://example.com/account/logout", "Sign out",
                "You have been signed out.",
                password("Password"), node("button", "Sign out", true));

        assertThat(detected(logout)).isFalse();
        assertThat(detected(signOut)).isFalse();
    }

    @Test
    void logoutButtonIsNotMistakenForLoginSubmit() {
        ObservationInfo page = page("https://example.com/account", "Account",
                "您已退出登录",
                password("密码"), node("button", "退出登录", true), node("button", "注销", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void plainArticleWithNavigationLoginLinkIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/posts/42", "如何配置浏览器",
                "登录 注册 阅读全文：这是一篇普通技术文章。",
                node("link", "登录", true), node("link", "注册", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void plainHomeWithNavigationLoginLinkIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/", "Example 首页",
                "欢迎访问，登录后可查看更多内容。",
                node("link", "登录", true), node("link", "Sign in", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void queryStringLoginPathIsNotALoginWall() {
        ObservationInfo page = page("https://example.com/?next=/login", "Home",
                "欢迎访问",
                node("link", "登录", true));

        assertThat(detected(page)).isFalse();
    }

    @Test
    void ordinaryChineseLoginWallIsDetected() {
        ObservationInfo page = page("https://example.com/login", "登录",
                "欢迎回来，请登录",
                node("textbox", "账号", true), password("密码"), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void loginPathWithPasswordFieldAloneIsDetected() {
        ObservationInfo page = page("https://example.com/login", "Welcome back",
                "请输入密码继续",
                password("Password"));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void expiredSessionPromptWithLoginActionIsDetected() {
        ObservationInfo page = page("https://example.com/home", "首页",
                "登录状态已过期，请重新登录后继续操作。",
                node("button", "重新登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void realLoginPageWithForgotPasswordLinkIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "登录",
                "账号登录 忘记密码？ 还没有账号？立即注册",
                node("textbox", "账号", true), password("密码"),
                node("link", "忘记密码", true), node("link", "找回密码", true),
                node("link", "注册", true), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void passwordLoginTitleWithForgotPasswordTextIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "密码登录",
                "密码登录 忘记密码 重置密码",
                password("请输入密码"), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void englishSignInLoginWallAndNumberedTitleAreDetected() {
        ObservationInfo signIn = page("https://example.com/signin", "Sign in",
                "Sign in to continue. Forgot password?",
                node("textbox", "Email", true), password("Password"),
                node("link", "Forgot password?", true), node("button", "Sign in", true));
        ObservationInfo numbered = page("https://example.com/sign-in", "Sign in 2",
                "Welcome back",
                node("link", "Sign out", true), password("Password"),
                node("button", "Sign in", true));

        assertThat(detected(signIn)).isTrue();
        assertThat(detected(numbered)).isTrue();
    }

    @Test
    void crossOriginLoginPagesAreNeverDetected() {
        for (String url : List.of("https://other.example/login", "http://example.com/login",
                "https://example.com:8443/login")) {
            ObservationInfo page = page(url, "登录", "请登录",
                    password("密码"), node("button", "登录", true));
            assertThat(LoginWallDetector.detected("https://example.com", page))
                    .as("cross-origin page %s", url).isFalse();
        }
    }

    @Test
    void disabledNodesAreIgnored() {
        ObservationInfo page = page("https://example.com/home", "Account",
                "账号中心",
                node("password", "密码", false), node("button", "登录", false),
                node("button", "退出登录", false));

        // 禁用节点不构成密码框/提交按钮；普通账号页没有登录墙信号。
        assertThat(detected(page)).isFalse();
    }

    @Test
    void loginPageWithPasswordChangeWordsInVisibleTextIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "登录",
                "欢迎登录 修改密码 忘记密码 重置密码",
                node("textbox", "账号", true), password("密码"), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void englishLoginPageWithChangeAndForgotPasswordWordsInVisibleTextIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "Sign in",
                "Welcome back. Change password. Forgot password? Forgot password.",
                node("textbox", "Email", true), password("Password"), node("button", "Sign in", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void chineseLoginTitleCombinedWithForgotPasswordIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "登录 - 忘记密码",
                "账号登录 忘记密码",
                node("textbox", "账号", true), password("密码"), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void englishLoginTitleCombinedWithForgotPasswordIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "Sign in - Forgot password",
                "Sign in  Forgot password?",
                node("textbox", "Email", true), password("Password"), node("button", "Sign in", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void loginTitleMentioningChangePasswordStillDetectsLoginForm() {
        ObservationInfo chinese = page("https://example.com/login", "登录 - 修改密码",
                "登录后可在账号安全中修改密码",
                node("textbox", "账号", true), password("密码"), node("button", "登录", true));
        ObservationInfo english = page("https://example.com/login", "Sign in - Change password",
                "Change your password after signing in",
                node("textbox", "Email", true), password("Password"), node("button", "Sign in", true));

        assertThat(detected(chinese)).isTrue();
        assertThat(detected(english)).isTrue();
    }

    @Test
    void loginPageWithChangePasswordAndForgotPasswordLinksIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "登录",
                "账号登录 修改密码 忘记密码 重置密码",
                node("textbox", "账号", true), password("密码"),
                node("link", "修改密码", true), node("link", "忘记密码", true),
                node("link", "重置密码", true), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void inputValuesAndPlainPageTextAreNotPasswordChangeEvidence() {
        ObservationInfo page = page("https://example.com/login", "登录",
                "修改密码 重置密码 忘记密码 change password",
                node("textbox", "账号", "修改密码 / change password", true),
                node("password", "密码", "new password", true),
                node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void passwordChangeTitlesMentioningLoginAreNotTreatedAsLoginTitle() {
        ObservationInfo change = page("https://example.com/account/profile", "修改登录密码",
                "修改登录密码", password("密码"), node("button", "下一步", true));
        ObservationInfo setup = page("https://example.com/account/profile", "设置登录密码",
                "设置登录密码后可使用密码登录", password("密码"), node("button", "保存", true));

        assertThat(detected(change)).isFalse();
        assertThat(detected(setup)).isFalse();
    }

    @Test
    void forgotAndResetPasswordPagesRemainNotLoginWalls() {
        ObservationInfo forgot = page("https://example.com/forgot-password", "忘记密码",
                "请输入注册邮箱找回密码 重置密码",
                node("textbox", "邮箱", true), password("新密码"), node("button", "重置密码", true));
        ObservationInfo reset = page("https://example.com/reset-password?token=abc", "重置密码",
                "请输入新密码完成重置",
                password("密码"), node("button", "重置密码", true));
        ObservationInfo englishForgot = page("https://example.com/forgot-password", "Forgot password",
                "Enter your email to reset your password.",
                node("textbox", "Email", true), node("button", "Reset password", true));
        ObservationInfo weaklyTitled = page("https://example.com/help/account-recovery", "忘记密码",
                "输入邮箱找回密码",
                node("textbox", "邮箱", true), node("button", "下一步", true));

        assertThat(detected(forgot)).isFalse();
        assertThat(detected(reset)).isFalse();
        assertThat(detected(englishForgot)).isFalse();
        assertThat(detected(weaklyTitled)).isFalse();
    }

    @Test
    void loginPageWithEnabledPasswordChangeAuxiliaryButtonIsStillALoginWall() {
        for (String auxiliary : List.of("修改密码", "重置密码", "Reset password")) {
            ObservationInfo page = page("https://example.com/login", "登录",
                    "账号登录 修改密码 重置密码",
                    node("textbox", "账号", true), password("密码"),
                    node("button", "登录", true), node("button", auxiliary, true));

            assertThat(detected(page)).as("auxiliary button: %s", auxiliary).isTrue();
        }

        ObservationInfo english = page("https://example.com/login", "Sign in",
                "Sign in to your account",
                node("textbox", "Email", true), password("Password"),
                node("button", "Reset password", true), node("button", "Sign in", true));

        assertThat(detected(english)).isTrue();
    }

    @Test
    void forgotPasswordEmailStepUnderLoginPathIsNotALoginWall() {
        ObservationInfo chinese = page("https://example.com/login/forgot", "登录 - 忘记密码",
                "请输入注册邮箱找回密码",
                node("textbox", "邮箱", true), node("button", "找回密码", true));
        ObservationInfo english = page("https://example.com/login/forgot", "Sign in - Forgot password",
                "Enter your email to reset your password",
                node("textbox", "Email", true), node("button", "Reset password", true));

        assertThat(detected(chinese)).isFalse();
        assertThat(detected(english)).isFalse();
    }

    @Test
    void loginPageWithForgotPasswordTitleAndLoginSubmitIsStillALoginWall() {
        ObservationInfo page = page("https://example.com/login", "登录 - 忘记密码",
                "账号登录 忘记密码",
                node("textbox", "账号", true), password("密码"),
                node("button", "找回密码", true), node("button", "登录", true));

        assertThat(detected(page)).isTrue();
    }

    @Test
    void singlePasswordResetStepUnderLoginPathIsNotALoginWall() {
        ObservationInfo chinese = page("https://example.com/login/forgot", "重置密码",
                "请输入新密码完成重置",
                password("新密码"), node("button", "重置密码", true));
        ObservationInfo english = page("https://example.com/login/forgot", "Reset password",
                "Enter a new password",
                password("New password"), node("button", "Reset password", true));

        assertThat(detected(chinese)).isFalse();
        assertThat(detected(english)).isFalse();
    }
}
