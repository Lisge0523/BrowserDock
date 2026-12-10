package com.minibrowser.server.m2.ws;

import com.minibrowser.server.m2.api.SessionDtos;
import com.minibrowser.server.m2.api.WsTicketDtos;
import com.minibrowser.server.m2.service.SessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 签发一次性 WS ticket。契约 {@code createWsTicket} 要求**发券前两道校验，缺一不可**。
 *
 * <p>本类现在的状态是**只做了第二道**，这是必须说清楚的一件事：
 *
 * <h2>① "Authorization 里的 JWT 必须是有效主体" —— 无法实现</h2>
 * server 里 M1 的鉴权还没有一行代码（{@code com.minibrowser.server.m1} 只有一个
 * {@code package-info.java} 占位，全仓库没有 JWT 过滤器、没有 SecurityConfig）。
 * 也就是说**本进程没有任何办法判断"这个 JWT 是谁"**——不是这里懒得做，是没有解析器。
 *
 * <p>为什么不去别处临时造一个：那会造出"只有 ws-ticket 认 JWT、其它所有接口都不认"
 * 的分裂状态。M3/M4/M6 调 {@code POST /sessions} 只带 {@code X-Project-Id} 就能建会话，
 * 而同一张 JWT 在 ws-ticket 上被校验——调用方会以为鉴权已经全链生效，从而按
 * "401 就刷新 token"来写前端，其它接口却永远不会返 401。**半个鉴权比没有鉴权更危险**，
 * 因为它会让人误判安全边界的位置。
 *
 * <p>所以这里选择"明确地不做"，并把接缝留成三步：
 * <ol>
 *   <li>Controller 已经把 {@code Authorization} 头接住了（{@code SessionController#createWsTicket}），
 *       不丢信息；</li>
 *   <li>本方法的 {@code authorization} 参数就是为了让 M1 落地后只改这个方法体；</li>
 *   <li>M1 需要提供的只有一样东西：<b>由 Authorization 得到主体标识（subject）</b>。
 *       主体拿来干什么见 ②。</li>
 * </ol>
 *
 * <p><b>② 落地后 ② 这一道要跟着改</b>：契约原话是"用 JWT 主体 + X-Project-Id 反查 session 归属"。
 * 现在 ② 只能做到"X-Project-Id 反查 session 归属"（{@link SessionService#get} 里的
 * 403 project-mismatch）。少了主体这一半，意味着**同一项目里任何持有 projectId 的调用方
 * 都能订阅任意会话的画面**——一期这是可接受的（项目内本来就没有细粒度权限，
 * 契约 C1 也没定义"项目内成员"），但它是一个真实的边界，不能假装不存在。
 */
@Service
public class WsTicketService {

    private static final Logger log = LoggerFactory.getLogger(WsTicketService.class);

    private final WsTicketStore tickets;
    private final SessionService sessions;
    private final String publicBaseUrl;

    public WsTicketService(WsTicketStore tickets,
                           SessionService sessions,
                           @Value("${app.m2.ws-public-base:ws://localhost:8080}") String publicBaseUrl) {
        this.tickets = tickets;
        this.sessions = sessions;
        this.publicBaseUrl = publicBaseUrl;
    }

    /**
     * 换一张票。
     *
     * <p>**会话不在 READY 也照发**，这一点是刻意的：契约给这个接口列的状态码只有
     * 401/403/404/500，没有 409。如果这里因为"会话已 STOPPED"返 409，调用方要么
     * 现编一个状态码分支，要么按 409 的通用规矩去"重新 getSession"——而它刚刚就是
     * 从 getSession 知道会话停了的。
     *
     * <p>照发之后，握手侧对终态会话回 {@code close(1000)}，语义正好是契约 §2.4 第一行
     * "会话已进入 STOPPED / FAILED，不要重连，按终态处理"。比 4401 好：4401 是
     * **唯一该自动重试的码**，发给一个死掉的会话会让前端一直换票重连。
     *
     * @param authorization 目前只用于留接缝，见类注释 ①
     */
    public WsTicketDtos.WsTicket issue(String projectId, String sessionId, String authorization) {
        if (authorization != null && !authorization.isBlank()) {
            // 不静默吞掉：带着 Authorization 来的调用方有理由认为自己被鉴权了。
            log.debug("M2 ws-ticket 收到 Authorization 头但当前无 JWT 解析器，按未鉴权处理（session={}）",
                    sessionId);
        }

        // ② 归属校验：不存在→404，不属于本项目→403。两者都**不签发**。
        SessionDtos.SessionResponse session = sessions.get(projectId, sessionId);

        String ticket = tickets.issue(session.sessionId(), projectId);
        log.debug("M2 会话 {} 签发 WS ticket（status={}，ttl={}s）",
                sessionId, session.status(), tickets.ttlSeconds());
        return new WsTicketDtos.WsTicket(ticket, wsUrl(sessionId), (int) tickets.ttlSeconds());
    }

    /**
     * 帧通道地址。**不带 ticket**——见 {@link WsTicketDtos.WsTicket} 的注释。
     *
     * <p>路径以 {@code /frames} 结尾而不是 {@code /ws/sessions/{id}}：契约 §2.0 专门解释了这件事
     * （将来加一条不推画面的 WS 时不撞名），且 {@code TakeoverResponse.frameWsUrl} 的描述
     * 就是这个形状。两处必须一致，否则 M4 拼出来的地址连不上。
     */
    private String wsUrl(String sessionId) {
        String base = publicBaseUrl == null ? "" : publicBaseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/ws/sessions/" + sessionId + "/frames";
    }
}
