package com.prism.aml.module.auth;

import java.util.List;

public record UserProfile(long userId, String username, String displayName, List<String> roles,
                          List<String> permissions, List<Menu> menus) {

    public record Menu(String code, String name, String parentCode, String path, int sortOrder) {
    }
}
