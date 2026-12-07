package com.prism.aml.module.system;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.common.PageResult;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.graph.GraphProjectionUnit;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class SystemAdministration {
    public record Role(
            long id, String code, String name, String description, List<Long> permissionIds) {}

    public record Permission(
            long id,
            Long parentId,
            String code,
            String name,
            String type,
            String path,
            int sortOrder) {}

    public record User(
            long id,
            String username,
            String displayName,
            boolean enabled,
            boolean locked,
            long tokenVersion,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            List<Long> roleIds) {}

    public record CreateUser(
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(max = 100) String displayName,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotNull @Size(max = 32) List<@NotNull @Positive Long> roleIds,
            Boolean enabled) {}

    public record UpdateUser(
            @Size(max = 64) String username,
            @Size(max = 100) String displayName,
            @Size(max = 32) List<@NotNull @Positive Long> roleIds) {}

    public record SetStatus(Boolean enabled, Boolean locked) {}

    public record PasswordChange(
            @NotBlank @Size(min = 8, max = 72) @JsonAlias("newPassword") String password) {}

    public record PermissionsChange(
            @NotNull @Size(max = 1000) List<@NotNull @Positive Long> permissionIds) {}

    public record Config(
            String configKey,
            JsonNode configValue,
            String description,
            Long updatedBy,
            LocalDateTime updatedAt) {}

    public record ConfigChange(
            @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9._-]{0,99}") @JsonAlias("key")
                    String configKey,
            @NotNull @JsonAlias("value") JsonNode configValue,
            @Size(max = 255) String description) {}

    private static final String USER_FIELDS =
            "SELECT id,username,display_name,enabled,locked,token_version,created_at,updated_at FROM sys_user";
    private final JdbcTemplate jdbc;
    private final SqlSupport sql;
    private final PasswordEncoder passwords;
    private final GraphWriteLock lock;
    private final GraphProjectionUnit projection;
    private final TransactionTemplate mysql;
    private final SystemSettings settings;
    private final RowMapper<User> userRow =
            (row, index) ->
                    new User(
                            row.getLong("id"),
                            row.getString("username"),
                            row.getString("display_name"),
                            row.getBoolean("enabled"),
                            row.getBoolean("locked"),
                            row.getLong("token_version"),
                            row.getObject("created_at", LocalDateTime.class),
                            row.getObject("updated_at", LocalDateTime.class),
                            List.of());

    public SystemAdministration(
            JdbcTemplate jdbc,
            SqlSupport sql,
            PasswordEncoder passwords,
            GraphWriteLock lock,
            GraphProjectionUnit projection,
            SystemSettings settings,
            @Qualifier("mysqlTransactionManager") PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.sql = sql;
        this.passwords = passwords;
        this.lock = lock;
        this.projection = projection;
        this.settings = settings;
        mysql = new TransactionTemplate(manager);
    }

    public PageResult<User> users(int page, int size, String query) {
        String keyword = query == null ? "" : query.strip();
        String conditions = " WHERE LOCATE(?,username)>0 OR LOCATE(?,display_name)>0";
        long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sys_user" + conditions, Long.class, keyword, keyword);
        var records =
                jdbc
                        .query(
                                USER_FIELDS + conditions + " ORDER BY id LIMIT ? OFFSET ?",
                                userRow,
                                keyword,
                                keyword,
                                size,
                                PageResult.offset(page, size))
                        .stream()
                        .map(this::withRoles)
                        .toList();
        return new PageResult<>(page, size, total, records);
    }

    public User create(CreateUser request) {
        String username = request.username().strip();
        return lock.execute(
                () ->
                        mysql.execute(
                                status -> {
                                    uniqueUsername(username, 0);
                                    var roles = validRoleIds(request.roleIds());
                                    long id =
                                            sql.insert(
                                                    "INSERT INTO sys_user(username,password_hash,display_name,enabled) VALUES(?,?,?,?)",
                                                    username,
                                                    hash(request.password()),
                                                    request.displayName().strip(),
                                                    request.enabled() == null || request.enabled());
                                    assignRoles(id, roles);
                                    return getUser(id);
                                }));
    }

    public User update(long id, UpdateUser request) {
        return lock.execute(
                () ->
                        mysql.execute(
                                status -> {
                                    var user = getUser(id);
                                    String username =
                                            request.username() == null
                                                    ? user.username()
                                                    : request.username().strip();
                                    String name =
                                            request.displayName() == null
                                                    ? user.displayName()
                                                    : request.displayName().strip();
                                    if (username.isEmpty() || name.isEmpty()) {
                                        throw SqlSupport.bad("用户名和显示名称不可为空");
                                    }
                                    uniqueUsername(username, id);
                                    jdbc.update(
                                            "UPDATE sys_user SET username=?,display_name=? WHERE id=?",
                                            username,
                                            name,
                                            id);
                                    if (request.roleIds() != null) {
                                        assignRoles(id, validRoleIds(request.roleIds()));
                                    }
                                    return getUser(id);
                                }));
    }

    public User status(long id, SetStatus request) {
        if (request.enabled() == null && request.locked() == null) {
            throw SqlSupport.bad("请提供 enabled 或 locked");
        }
        return lock.execute(
                () ->
                        mysql.execute(
                                status -> {
                                    getUser(id);
                                    jdbc.update(
                                            """
                    UPDATE sys_user SET enabled=COALESCE(?,enabled),locked=COALESCE(?,locked),
                    token_version=token_version+1 WHERE id=?
                    """,
                                            request.enabled(),
                                            request.locked(),
                                            id);
                                    return getUser(id);
                                }));
    }

    public void reset(long id, PasswordChange request) {
        lock.execute(
                () ->
                        mysql.execute(
                                status -> {
                                    getUser(id);
                                    jdbc.update(
                                            "UPDATE sys_user SET password_hash=?,token_version=token_version+1 WHERE id=?",
                                            hash(request.password()),
                                            id);
                                    return null;
                                }));
    }

    public List<Role> roles() {
        return jdbc
                .query(
                        "SELECT id,code,name,description FROM sys_role ORDER BY id",
                        (row, index) ->
                                new Role(
                                        row.getLong("id"),
                                        row.getString("code"),
                                        row.getString("name"),
                                        row.getString("description"),
                                        List.of()))
                .stream()
                .map(this::withPermissions)
                .toList();
    }

    public List<Permission> permissions() {
        return jdbc.query(
                "SELECT * FROM sys_permission ORDER BY parent_id,sort_order,id",
                (row, i) ->
                        new Permission(
                                row.getLong("id"),
                                row.getObject("parent_id", Long.class),
                                row.getString("code"),
                                row.getString("name"),
                                row.getString("type"),
                                row.getString("path"),
                                row.getInt("sort_order")));
    }

    public Role assignPermissions(long id, PermissionsChange input) {
        return lock.execute(
                () ->
                        mysql.execute(
                                status -> {
                                    var role =
                                            SqlSupport.require(
                                                    jdbc.query(
                                                            "SELECT id,code,name,description FROM sys_role WHERE id=?",
                                                            (row, i) ->
                                                                    new Role(
                                                                            row.getLong("id"),
                                                                            row.getString("code"),
                                                                            row.getString("name"),
                                                                            row.getString(
                                                                                    "description"),
                                                                            List.of()),
                                                            id),
                                                    "角色");
                                    var allowed =
                                            input.permissionIds().stream().distinct().toList();
                                    var known =
                                            new HashSet<>(
                                                    jdbc.queryForList(
                                                            "SELECT id FROM sys_permission",
                                                            Long.class));
                                    if (!known.containsAll(allowed)) {
                                        throw SqlSupport.bad("权限 ID 不存在");
                                    }
                                    jdbc.update(
                                            "DELETE FROM sys_role_permission WHERE role_id=?", id);
                                    if (!allowed.isEmpty()) {
                                        jdbc.batchUpdate(
                                                "INSERT INTO sys_role_permission(role_id,permission_id) VALUES(?,?)",
                                                allowed.stream()
                                                        .map(
                                                                permission ->
                                                                        new Object[] {
                                                                            id, permission
                                                                        })
                                                        .toList());
                                    }
                                    return withPermissions(role);
                                }));
    }

    public List<Config> configs() {
        Map<String, Config> values = new LinkedHashMap<>();
        jdbc.query(
                "SELECT * FROM sys_config WHERE config_key NOT LIKE 'internal.%' ORDER BY config_key",
                row -> {
                    Config entry = config(row);
                    values.put(entry.configKey(), entry);
                });
        values.putIfAbsent(
                "risk.weights",
                new Config(
                        "risk.weights",
                        sql.parse(sql.json(settings.weights())),
                        "规则、图谱和标签的融合权重",
                        null,
                        null));
        values.putIfAbsent(
                "alerts.thresholds",
                new Config(
                        "alerts.thresholds",
                        sql.parse(sql.json(settings.alertThresholds())),
                        "预警的高危和中危阈值",
                        null,
                        null));
        return List.copyOf(values.values());
    }

    public Config saveConfig(ConfigChange input, long actor) {
        String key = input.configKey();
        if (key.regionMatches(true, 0, "internal.", 0, 9)
                || input.configValue().isNull()
                || input.configValue().toString().length() > 16384) {
            throw SqlSupport.bad("配置键或配置值无效");
        }
        if (key.equals("risk.weights")) {
            settings.weights(input.configValue());
        }
        if (key.equals("alerts.thresholds")) {
            settings.thresholds(input.configValue());
        }
        java.util.function.Supplier<Config> save =
                () -> {
                    jdbc.update(
                            """
                    INSERT INTO sys_config(config_key,config_value,description,updated_by) VALUES(?,?,?,?) AS incoming
                    ON DUPLICATE KEY UPDATE config_value=incoming.config_value,description=incoming.description,updated_by=incoming.updated_by
                    """,
                            key,
                            sql.json(input.configValue()),
                            input.description(),
                            actor);
                    return SqlSupport.require(
                            jdbc.query(
                                    "SELECT * FROM sys_config WHERE config_key=?",
                                    (row, i) -> config(row),
                                    key),
                            "系统配置");
                };
        return key.equals("risk.weights")
                ? projection.change(false, save)
                : lock.execute(() -> mysql.execute(status -> save.get()));
    }

    private Config config(java.sql.ResultSet row) throws java.sql.SQLException {
        return new Config(
                row.getString("config_key"),
                sql.parse(row.getString("config_value")),
                row.getString("description"),
                row.getObject("updated_by", Long.class),
                row.getObject("updated_at", LocalDateTime.class));
    }

    private Role withPermissions(Role role) {
        return new Role(
                role.id(),
                role.code(),
                role.name(),
                role.description(),
                jdbc.queryForList(
                        "SELECT permission_id FROM sys_role_permission WHERE role_id=? ORDER BY permission_id",
                        Long.class,
                        role.id()));
    }

    private User getUser(long id) {
        return withRoles(
                SqlSupport.require(jdbc.query(USER_FIELDS + " WHERE id=?", userRow, id), "用户"));
    }

    private User withRoles(User user) {
        return new User(
                user.id(),
                user.username(),
                user.displayName(),
                user.enabled(),
                user.locked(),
                user.tokenVersion(),
                user.createdAt(),
                user.updatedAt(),
                jdbc.queryForList(
                        "SELECT role_id FROM sys_user_role WHERE user_id=? ORDER BY role_id",
                        Long.class,
                        user.id()));
    }

    private List<Long> validRoleIds(List<Long> ids) {
        var result = ids.stream().distinct().toList();
        if (!new HashSet<>(jdbc.queryForList("SELECT id FROM sys_role", Long.class))
                .containsAll(result)) {
            throw SqlSupport.bad("角色 ID 不存在");
        }
        return result;
    }

    private void assignRoles(long id, List<Long> roles) {
        jdbc.update("DELETE FROM sys_user_role WHERE user_id=?", id);
        if (!roles.isEmpty()) {
            jdbc.batchUpdate(
                    "INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",
                    roles.stream().map(role -> new Object[] {id, role}).toList());
        }
    }

    private void uniqueUsername(String name, long id) {
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM sys_user WHERE username=? AND id<>?)",
                        Boolean.class,
                        name,
                        id))) {
            throw SqlSupport.conflict("用户名已存在");
        }
    }

    private String hash(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw SqlSupport.bad("密码的 UTF-8 编码不可超过 72 字节");
        }
        return passwords.encode(password);
    }
}
