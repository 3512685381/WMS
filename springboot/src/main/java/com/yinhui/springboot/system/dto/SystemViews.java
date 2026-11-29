package com.yinhui.springboot.system.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 系统管理查询视图，字段可直接用于管理页面。
 */
public final class SystemViews {

    private SystemViews() {
    }

    public record RoleOption(Long id, String roleCode, String roleName) {
    }

    public record UserView(
            Long id,
            String username,
            String nickname,
            String phone,
            Integer status,
            List<RoleOption> roles,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    public record RoleView(
            Long id,
            String roleCode,
            String roleName,
            Integer status,
            long userCount,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    public record MenuView(
            Long id,
            Long parentId,
            String menuName,
            String path,
            String component,
            String icon,
            String menuType,
            String perms,
            Integer sortOrder,
            List<MenuView> children) {
    }
}
