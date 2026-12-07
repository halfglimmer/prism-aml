package com.prism.aml.config;

import com.prism.aml.module.alert.AlertPushService;
import com.prism.aml.security.JwtTokenProvider;
import com.prism.aml.security.RbacPrincipal;
import com.prism.aml.security.RbacUserDetailsService;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {
    private final SecurityProperties properties;
    private final JwtTokenProvider tokens;
    private final RbacUserDetailsService users;
    private final Map<String, String> sessions = new ConcurrentHashMap<>();

    public WebSocketConfig(
            SecurityProperties properties, JwtTokenProvider tokens, RbacUserDetailsService users) {
        this.properties = properties;
        this.tokens = tokens;
        this.users = users;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] origins = properties.corsAllowedOrigins().toArray(String[]::new);
        registry.addEndpoint("/ws").setAllowedOrigins(origins);
        registry.addEndpoint("/ws").setAllowedOrigins(origins).withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setPreservePublishOrder(true);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(
                new ChannelInterceptor() {
                    @Override
                    public Message<?> preSend(Message<?> message, MessageChannel channel) {
                        var frame =
                                MessageHeaderAccessor.getAccessor(
                                        message, StompHeaderAccessor.class);
                        if (frame == null || frame.getCommand() == null) {
                            return message;
                        }
                        StompCommand command = frame.getCommand();
                        if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
                            String header = frame.getFirstNativeHeader("Authorization");
                            if (header == null) {
                                header = frame.getFirstNativeHeader("authorization");
                            }
                            if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                                throw new AccessDeniedException("需要有效的访问令牌");
                            }
                            String jwt = header.substring(7);
                            RbacPrincipal principal = authorized(jwt);
                            frame.setUser(
                                    UsernamePasswordAuthenticationToken.authenticated(
                                            principal, null, principal.getAuthorities()));
                            frame.removeNativeHeader("Authorization");
                            frame.removeNativeHeader("authorization");
                            sessions.put(frame.getSessionId(), jwt);
                        } else if (command == StompCommand.SUBSCRIBE) {
                            if (!AlertPushService.DESTINATION.equals(frame.getDestination())) {
                                throw new AccessDeniedException("订阅路径未授权");
                            }
                            authorized(sessions.get(frame.getSessionId()));
                        } else if (command == StompCommand.SEND) {
                            throw new AccessDeniedException("客户端无权发布预警");
                        }
                        return message;
                    }
                });
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(
                new ChannelInterceptor() {
                    @Override
                    public Message<?> preSend(Message<?> message, MessageChannel channel) {
                        var headers = message.getHeaders();
                        if (SimpMessageHeaderAccessor.getMessageType(headers)
                                == SimpMessageType.MESSAGE) {
                            String id = SimpMessageHeaderAccessor.getSessionId(headers);
                            try {
                                authorized(id == null ? null : sessions.get(id));
                            } catch (RuntimeException denied) {
                                return null;
                            }
                        }
                        return message;
                    }
                });
    }

    @EventListener
    public void disconnected(SessionDisconnectEvent event) {
        sessions.remove(event.getSessionId());
    }

    private RbacPrincipal authorized(String jwt) {
        if (jwt == null) {
            throw new AccessDeniedException("需要有效的访问令牌");
        }
        RbacPrincipal user = users.loadTokenUser(tokens.verifyAccessToken(jwt));
        if (!user.profile().permissions().contains("alerts:subscribe")
                || user.profile().roles().stream()
                        .noneMatch(role -> role.equals("ANALYST") || role.equals("RISK_ADMIN"))) {
            throw new AccessDeniedException("没有实时预警订阅权限");
        }
        return user;
    }
}
