package com.prism.aml.security;

import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.io.Serializable;

@Component
public class RbacPermissionEvaluator implements PermissionEvaluator {

    @Override
    public boolean hasPermission(Authentication authentication, Object target, Object permission) {
        return target == null
                && authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof RbacPrincipal user
                && permission instanceof String code && user.profile().permissions().contains(code);
    }

    @Override
    public boolean hasPermission(Authentication authentication, Serializable targetId, String targetType, Object permission) {
        return false;
    }
}
