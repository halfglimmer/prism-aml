package com.prism.aml.module.auth;

import com.prism.aml.security.JwtTokenProvider;
import com.prism.aml.security.RbacPrincipal;
import com.prism.aml.security.RbacUserDetailsService;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

@Service
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider tokens;
    private final RbacUserDetailsService users;

    public AuthService(AuthenticationManager authenticationManager, JwtTokenProvider tokens, RbacUserDetailsService users) {
        this.authenticationManager = authenticationManager;
        this.tokens = tokens;
        this.users = users;
    }

    public TokenResponse login(String username, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BadCredentialsException("认证失败");
        }
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(username, password));
        RbacPrincipal user = (RbacPrincipal) authentication.getPrincipal();
        return issueAccess(user, tokens.issueRefreshToken(user));
    }

    public TokenResponse refresh(String refreshToken) {
        RbacPrincipal user = users.loadTokenUser(tokens.verifyRefreshToken(refreshToken));
        return issueAccess(user, refreshToken);
    }

    private TokenResponse issueAccess(RbacPrincipal user, String refreshToken) {
        return new TokenResponse(tokens.issueAccessToken(user), refreshToken, "Bearer", tokens.accessExpiresInSeconds());
    }

    public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {
    }
}
