package com.yinhui.springboot.system.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 系统管理请求体。密码只在创建和重置时接收，任何响应都不返回密码散列。
 */
public final class SystemRequests {

    private SystemRequests() {
    }

    public record UserCreate(
            @NotBlank(message = "用户名不能为空")
            @Pattern(regexp = "[A-Za-z0-9_.-]{3,64}", message = "用户名只能包含字母、数字、点、下划线或连字符")
            String username,
            @NotBlank(message = "密码不能为空") String password,
            @NotBlank(message = "姓名不能为空") @Size(max = 64, message = "姓名最多 64 个字符")
            String nickname,
            @Size(max = 32, message = "电话最多 32 个字符") String phone,
            @Min(value = 0, message = "状态只能为 0 或 1") @Max(value = 1, message = "状态只能为 0 或 1")
            Integer status,
            @NotEmpty(message = "请至少分配一个角色") @Size(max = 20, message = "最多分配 20 个角色")
            List<Long> roleIds) {
    }

    public record UserUpdate(
            @NotBlank(message = "姓名不能为空") @Size(max = 64, message = "姓名最多 64 个字符")
            String nickname,
            @Size(max = 32, message = "电话最多 32 个字符") String phone,
            @Min(value = 0, message = "状态只能为 0 或 1") @Max(value = 1, message = "状态只能为 0 或 1")
            Integer status) {
    }

    public record PasswordReset(@NotBlank(message = "新密码不能为空") String password) {
    }

    public record UserRoleAssign(
            @NotEmpty(message = "请至少分配一个角色") @Size(max = 20, message = "最多分配 20 个角色")
            List<Long> roleIds) {
    }

    public record RoleSave(
            @NotBlank(message = "角色编码不能为空")
            @Pattern(regexp = "[A-Z][A-Z0-9_]{1,31}", message = "角色编码需为 2-32 位大写字母、数字或下划线")
            String roleCode,
            @NotBlank(message = "角色名称不能为空") @Size(max = 64, message = "角色名称最多 64 个字符")
            String roleName,
            @Min(value = 0, message = "状态只能为 0 或 1") @Max(value = 1, message = "状态只能为 0 或 1")
            Integer status) {
    }

    public record MenuSave(
            Long parentId,
            @NotBlank(message = "菜单名称不能为空") @Size(max = 64, message = "菜单名称最多 64 个字符")
            String menuName,
            @Size(max = 160, message = "路由地址最多 160 个字符") String path,
            @Size(max = 160, message = "组件路径最多 160 个字符") String component,
            @Size(max = 64, message = "图标最多 64 个字符") String icon,
            @NotBlank(message = "菜单类型不能为空")
            @Pattern(regexp = "M|C|F", message = "菜单类型只能为 M、C 或 F") String menuType,
            @Size(max = 96, message = "权限标识最多 96 个字符") String perms,
            Integer sortOrder) {
    }

    public record RoleMenuAssign(
            @NotNull(message = "菜单列表不能为空") @Size(max = 500, message = "最多授权 500 个菜单")
            List<Long> menuIds) {
    }
}
