package com.prism.aml.module.auth;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface RbacMapper {

    String ACCOUNT_COLUMNS = "id, username, password_hash, display_name, enabled, locked, token_version";

    @Select("SELECT " + ACCOUNT_COLUMNS + " FROM sys_user WHERE username = #{username}")
    Account findAccountByUsername(@Param("username") String username);

    @Select("SELECT " + ACCOUNT_COLUMNS + " FROM sys_user WHERE id = #{id}")
    Account findAccountById(@Param("id") long id);

    @Select("""
            SELECT role.code AS role_code, permission.code, permission.name, permission.type,
                   permission.path, parent.code AS parent_code, permission.sort_order
            FROM sys_user_role user_role
            JOIN sys_role role ON role.id = user_role.role_id
            LEFT JOIN sys_role_permission role_permission ON role_permission.role_id = role.id
            LEFT JOIN sys_permission permission ON permission.id = role_permission.permission_id
            LEFT JOIN sys_permission parent ON parent.id = permission.parent_id
            WHERE user_role.user_id = #{userId}
            ORDER BY permission.parent_id IS NOT NULL, permission.sort_order, permission.id, role.code
            """)
    List<Grant> findGrants(@Param("userId") long userId);

    record Account(long id, String username, String passwordHash, String displayName,
                   boolean enabled, boolean locked, long tokenVersion) {
    }

    record Grant(String roleCode, String code, String name, String type, String path, String parentCode,
                 Integer sortOrder) {
    }
}
