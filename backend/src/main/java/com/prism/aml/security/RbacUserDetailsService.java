package com.prism.aml.security;

import com.prism.aml.module.auth.RbacMapper;
import com.prism.aml.module.auth.RbacMapper.Account;
import com.prism.aml.module.auth.RbacMapper.Grant;
import com.prism.aml.module.auth.UserProfile;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

@Service
@Transactional(transactionManager = "mysqlTransactionManager", readOnly = true)
public class RbacUserDetailsService implements UserDetailsService {

    private final RbacMapper mapper;

    public RbacUserDetailsService(RbacMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public RbacPrincipal loadUserByUsername(String username) {
        Account account = mapper.findAccountByUsername(username);
        if (account == null) {
            throw new UsernameNotFoundException("用户不存在");
        }
        return buildPrincipal(account, account.passwordHash());
    }

    public RbacPrincipal loadTokenUser(JwtTokenProvider.VerifiedToken token) {
        Account account = mapper.findAccountById(token.userId());
        if (account == null || !account.enabled() || account.locked() || account.tokenVersion() != token.version()) {
            throw new BadCredentialsException("会话已失效");
        }
        return buildPrincipal(account, null);
    }

    private RbacPrincipal buildPrincipal(Account account, String passwordHash) {
        Set<String> roles = new TreeSet<>();
        Map<String, Grant> permissions = new LinkedHashMap<>();
        for (Grant grant : mapper.findGrants(account.id())) {
            roles.add(grant.roleCode());
            if (grant.code() != null) {
                permissions.putIfAbsent(grant.code(), grant);
            }
        }

        List<UserProfile.Menu> menus = permissions.values().stream()
                .filter(grant -> "MENU".equals(grant.type()))
                .map(grant -> new UserProfile.Menu(grant.code(), grant.name(), grant.parentCode(),
                        grant.path(), grant.sortOrder()))
                .toList();
        UserProfile profile = new UserProfile(account.id(), account.username(), account.displayName(),
                List.copyOf(roles), List.copyOf(permissions.keySet()), menus);
        return new RbacPrincipal(profile, account.enabled(), account.locked(), account.tokenVersion(), passwordHash);
    }
}
