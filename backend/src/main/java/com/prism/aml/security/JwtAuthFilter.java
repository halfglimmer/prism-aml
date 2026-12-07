package com.prism.aml.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;

public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider tokens;
    private final RbacUserDetailsService users;
    private final SecurityErrorHandler errors;
    private final HandlerExceptionResolver exceptionResolver;
    private final RequestMatcher anonymousEndpoints;

    public JwtAuthFilter(JwtTokenProvider tokens, RbacUserDetailsService users, SecurityErrorHandler errors,
            HandlerExceptionResolver exceptionResolver, RequestMatcher anonymousEndpoints) {
        this.tokens = tokens;
        this.users = users;
        this.errors = errors;
        this.exceptionResolver = exceptionResolver;
        this.anonymousEndpoints = anonymousEndpoints;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return anonymousEndpoints.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            try {
                String token = authorization.substring(BEARER_PREFIX.length());
                RbacPrincipal user = users.loadTokenUser(tokens.verifyAccessToken(token));
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
                SecurityContextHolder.setContext(context);
            } catch (AuthenticationException exception) {
                SecurityContextHolder.clearContext();
                errors.commence(request, response, exception);
                return;
            } catch (RuntimeException exception) {
                if (exceptionResolver.resolveException(request, response, null, exception) == null) {
                    throw exception;
                }
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
