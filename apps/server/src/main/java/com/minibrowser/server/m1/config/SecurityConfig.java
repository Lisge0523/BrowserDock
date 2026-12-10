package com.minibrowser.server.m1.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 鉴权过滤器链（过渡态）。
 *
 * <p>本阶段只引入依赖与骨架，所有请求一律放行，接口状态码与响应体与接入前一致：
 * /api/sessions 等已联调接口不会被拦截，也不会触发 Basic Auth 弹框（响应不带 WWW-Authenticate）。
 * 唯一差异是新增了 Spring Security 默认安全响应头（Cache-Control: no-store、X-Frame-Options: DENY 等）。
 * 不能写成「只放行 /api/health、其余 authenticated()」，否则这些接口会立刻 401。
 *
 * <p>下一步（鉴权 PR）在 JwtDecoder（HS256）、AuthenticationEntryPoint（401 + problem+json）、
 * AccessDeniedHandler（403 + problem+json）就绪后，把 anyRequest().permitAll() 换成
 * 「放行 /api/health、/api/auth/register、/api/auth/login，其余 authenticated()」，
 * 并与前端 token 注入同一天切换。
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // 纯 API、无 Cookie 会话；不关闭会让注册、登录等 POST 返回 403
                .csrf(AbstractHttpConfigurer::disable)
                // JWT 无状态，不创建 HttpSession
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 过渡态：全放行，保持现有接口行为不变
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
