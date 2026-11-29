package com.yinhui.springboot.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yinhui.springboot.common.exception.ApiException;
import com.yinhui.springboot.system.dto.SystemRequests;
import com.yinhui.springboot.system.dto.SystemViews;
import com.yinhui.springboot.system.entity.SysMenu;
import com.yinhui.springboot.system.entity.SysRole;
import com.yinhui.springboot.system.entity.SysUser;
import com.yinhui.springboot.system.mapper.SysMenuMapper;
import com.yinhui.springboot.system.mapper.SysRoleMapper;
import com.yinhui.springboot.system.mapper.SysRoleMenuMapper;
import com.yinhui.springboot.system.mapper.SysUserMapper;
import com.yinhui.springboot.system.mapper.SysUserRoleMapper;
import com.yinhui.springboot.wms.dto.PageResult;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 用户、角色和菜单维护。用户删除采用软删除以保留业务审计引用，用户角色和角色菜单授权在事务内整体替换。
 */
@Service
public class SystemAdminService {

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysMenuMapper menuMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final PasswordEncoder passwordEncoder;

    public SystemAdminService(SysUserMapper userMapper, SysRoleMapper roleMapper, SysMenuMapper menuMapper,
            SysUserRoleMapper userRoleMapper, SysRoleMenuMapper roleMenuMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.menuMapper = menuMapper;
        this.userRoleMapper = userRoleMapper;
        this.roleMenuMapper = roleMenuMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public PageResult<SystemViews.UserView> users(String keyword, Integer status, long page, long size) {
        String normalized = trim(keyword);
        Page<SysUser> result = userMapper.selectPage(new Page<>(page, size, true),
                Wrappers.<SysUser>lambdaQuery()
                        .eq(status != null, SysUser::getStatus, status)
                        .and(normalized != null, query -> query
                                .like(SysUser::getUsername, normalized)
                                .or().like(SysUser::getNickname, normalized)
                                .or().like(SysUser::getPhone, normalized))
                        .orderByAsc(SysUser::getId));
        List<SystemViews.UserView> records = result.getRecords().stream()
                .map(user -> toUserView(user, userRoleMapper.selectRoleOptions(user.getId())))
                .toList();
        return PageResult.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Transactional
    public long createUser(SystemRequests.UserCreate request, long operatorId) {
        String username = request.username().strip();
        Long sameUsername = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, username));
        if (sameUsername != null && sameUsername > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "用户名已存在：" + username);
        }
        validatePassword(request.password());
        List<Long> roleIds = normalizeIds(request.roleIds(), "角色");
        requireRoles(roleIds);

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setNickname(request.nickname().strip());
        user.setPhone(trim(request.phone()));
        user.setStatus(request.status() == null ? 1 : request.status());
        user.setCreatedBy(operatorId);
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "用户名已存在：" + username);
        }
        replaceUserRoles(user.getId(), roleIds, operatorId);
        return user.getId();
    }

    @Transactional
    public void updateUser(long id, SystemRequests.UserUpdate request, long operatorId) {
        SysUser user = requireUser(id);
        if (id == operatorId && Integer.valueOf(0).equals(request.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "不能停用当前登录账号");
        }
        List<Long> currentRoleIds = userRoleMapper.selectRoleIds(id);
        boolean remainsAdmin = Integer.valueOf(1).equals(request.status()) && hasAdminRole(currentRoleIds);
        if (Integer.valueOf(1).equals(user.getStatus()) && hasAdminRole(currentRoleIds) && !remainsAdmin) {
            requireAnotherActiveAdmin(id);
        }

        userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, id)
                .set(SysUser::getNickname, request.nickname().strip())
                .set(SysUser::getPhone, trim(request.phone()))
                .set(SysUser::getStatus, request.status()));
    }

    @Transactional
    public void assignRoles(long id, SystemRequests.UserRoleAssign request, long operatorId) {
        SysUser user = requireUser(id);
        List<Long> roleIds = normalizeIds(request.roleIds(), "角色");
        Map<Long, SysRole> roles = requireRoles(roleIds);
        boolean remainsAdmin = Integer.valueOf(1).equals(user.getStatus())
                && roles.values().stream().anyMatch(role -> isAdminRole(role.getRoleCode()));
        if (Integer.valueOf(1).equals(user.getStatus()) && hasAdminRole(userRoleMapper.selectRoleIds(id))
                && !remainsAdmin) {
            requireAnotherActiveAdmin(id);
        }
        replaceUserRoles(id, roleIds, operatorId);
    }

    @Transactional
    public void resetPassword(long id, SystemRequests.PasswordReset request) {
        requireUser(id);
        validatePassword(request.password());
        userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, id)
                .set(SysUser::getPassword, passwordEncoder.encode(request.password())));
    }

    @Transactional
    public void deleteUser(long id, long operatorId) {
        requireUser(id);
        if (id == operatorId) {
            throw new ApiException(HttpStatus.CONFLICT, "不能删除当前登录账号");
        }
        if (Integer.valueOf(1).equals(requireUser(id).getStatus()) && hasAdminRole(userRoleMapper.selectRoleIds(id))) {
            requireAnotherActiveAdmin(id);
        }
        userMapper.deleteById(id);
        userRoleMapper.deleteByUser(id);
    }

    @Transactional(readOnly = true)
    public List<SystemViews.RoleView> roles() {
        List<SysRole> roles = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                .orderByAsc(SysRole::getId));
        return roles.stream()
                .map(role -> new SystemViews.RoleView(role.getId(), role.getRoleCode(), role.getRoleName(),
                        role.getStatus(), roleMapper.countUsers(role.getId()), role.getCreatedAt(), role.getUpdatedAt()))
                .toList();
    }

    @Transactional
    public long createRole(SystemRequests.RoleSave request, long operatorId) {
        String roleCode = request.roleCode().strip();
        requireRoleCodeAvailable(roleCode, null);
        SysRole role = new SysRole();
        role.setRoleCode(roleCode);
        role.setRoleName(request.roleName().strip());
        role.setStatus(request.status() == null ? 1 : request.status());
        role.setCreatedBy(operatorId);
        try {
            roleMapper.insert(role);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "角色编码已存在：" + roleCode);
        }
        return role.getId();
    }

    @Transactional
    public void updateRole(long id, SystemRequests.RoleSave request, long operatorId) {
        SysRole role = requireRole(id);
        String roleCode = request.roleCode().strip();
        if (isAdminRole(role.getRoleCode()) && !role.getRoleCode().equals(roleCode)) {
            throw new ApiException(HttpStatus.CONFLICT, "内置管理员角色编码不能修改");
        }
        requireRoleCodeAvailable(roleCode, id);
        if (isAdminRole(role.getRoleCode()) && Integer.valueOf(0).equals(request.status())
                && userMapper.countActiveAdminsExcludingRole(id) == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "至少需要保留一个启用的管理员角色");
        }
        roleMapper.update(null, Wrappers.<SysRole>lambdaUpdate()
                .eq(SysRole::getId, id)
                .set(SysRole::getRoleCode, roleCode)
                .set(SysRole::getRoleName, request.roleName().strip())
                .set(SysRole::getStatus, request.status()));
    }

    @Transactional
    public void deleteRole(long id) {
        SysRole role = requireRole(id);
        if (isAdminRole(role.getRoleCode())) {
            throw new ApiException(HttpStatus.CONFLICT, "内置管理员角色不能删除");
        }
        if (roleMapper.countUsers(id) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "角色已分配给用户，不能删除");
        }
        roleMenuMapper.deleteByRole(id);
        roleMapper.deleteById(id);
    }

    @Transactional(readOnly = true)
    public List<Long> roleMenus(long roleId) {
        requireRole(roleId);
        return roleMenuMapper.selectMenuIds(roleId);
    }

    @Transactional
    public void assignMenus(long roleId, SystemRequests.RoleMenuAssign request, long operatorId) {
        requireRole(roleId);
        List<Long> menuIds = normalizeIds(request.menuIds(), "菜单");
        if (!menuIds.isEmpty()) {
            List<SysMenu> menus = menuMapper.selectByIds(menuIds);
            if (menus.size() != menuIds.size()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "存在无效菜单");
            }
        }
        roleMenuMapper.deleteByRole(roleId);
        for (Long menuId : menuIds) {
            roleMenuMapper.insertGrant(roleId, menuId, operatorId);
        }
    }

    @Transactional(readOnly = true)
    public List<SystemViews.MenuView> menuTree() {
        List<SysMenu> menus = menuMapper.selectList(Wrappers.<SysMenu>lambdaQuery()
                .orderByAsc(SysMenu::getSortOrder)
                .orderByAsc(SysMenu::getId));
        Map<Long, List<SysMenu>> children = new HashMap<>();
        for (SysMenu menu : menus) {
            children.computeIfAbsent(menu.getParentId(), ignored -> new ArrayList<>()).add(menu);
        }
        return buildMenuTree(children, null);
    }

    @Transactional
    public long createMenu(SystemRequests.MenuSave request, long operatorId) {
        validateMenu(request, null);
        if (request.parentId() != null) {
            requireMenuParent(request.parentId(), null);
        }
        SysMenu menu = new SysMenu();
        applyMenu(menu, request);
        menu.setCreatedBy(operatorId);
        try {
            menuMapper.insert(menu);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "路由地址已存在");
        }
        return menu.getId();
    }

    @Transactional
    public void updateMenu(long id, SystemRequests.MenuSave request, long operatorId) {
        SysMenu menu = requireMenu(id);
        validateMenu(request, id);
        if (request.parentId() != null) {
            requireMenuParent(request.parentId(), id);
        }
        applyMenu(menu, request);
        try {
            menuMapper.updateById(menu);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "路由地址已存在");
        }
    }

    @Transactional
    public void deleteMenu(long id) {
        requireMenu(id);
        if (menuMapper.countChildren(id) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "菜单下已有子菜单，不能删除");
        }
        if (menuMapper.countRoleLinks(id) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "菜单已授权给角色，不能删除");
        }
        menuMapper.deleteById(id);
    }

    private SystemViews.UserView toUserView(SysUser user, List<SysUserRoleMapper.RoleOptionRow> rows) {
        List<SystemViews.RoleOption> roles = rows.stream()
                .map(row -> new SystemViews.RoleOption(row.id(), row.roleCode(), row.roleName()))
                .toList();
        return new SystemViews.UserView(user.getId(), user.getUsername(), user.getNickname(), user.getPhone(),
                user.getStatus(), roles, user.getCreatedAt(), user.getUpdatedAt());
    }

    private void replaceUserRoles(long userId, List<Long> roleIds, long operatorId) {
        userRoleMapper.deleteByUser(userId);
        for (Long roleId : roleIds) {
            userRoleMapper.insertGrant(userId, roleId, operatorId);
        }
    }

    private Map<Long, SysRole> requireRoles(List<Long> roleIds) {
        if (roleIds.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "请至少分配一个角色");
        }
        List<SysRole> roles = roleMapper.selectByIds(roleIds);
        Map<Long, SysRole> byId = roles.stream()
                .collect(Collectors.toMap(SysRole::getId, Function.identity()));
        if (byId.size() != roleIds.size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "存在无效角色");
        }
        for (SysRole role : roles) {
            if (!Integer.valueOf(1).equals(role.getStatus())) {
                throw new ApiException(HttpStatus.CONFLICT, "角色已停用，不能分配：" + role.getRoleName());
            }
        }
        return byId;
    }

    private void requireAnotherActiveAdmin(long excludedUserId) {
        if (userMapper.countActiveAdminsExcludingUser(excludedUserId) == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "至少需要保留一个启用的管理员账号");
        }
    }

    private boolean hasAdminRole(List<Long> roleIds) {
        if (roleIds.isEmpty()) {
            return false;
        }
        return roleMapper.selectByIds(roleIds).stream()
                .anyMatch(role -> isAdminRole(role.getRoleCode()) && Integer.valueOf(1).equals(role.getStatus()));
    }

    private void requireRoleCodeAvailable(String roleCode, Long currentId) {
        Long sameCode = roleMapper.selectCount(Wrappers.<SysRole>lambdaQuery()
                .eq(SysRole::getRoleCode, roleCode)
                .ne(currentId != null, SysRole::getId, currentId));
        if (sameCode != null && sameCode > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "角色编码已存在：" + roleCode);
        }
    }

    private SysUser requireUser(long id) {
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    private SysRole requireRole(long id) {
        SysRole role = roleMapper.selectById(id);
        if (role == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "角色不存在");
        }
        return role;
    }

    private SysMenu requireMenu(long id) {
        SysMenu menu = menuMapper.selectById(id);
        if (menu == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "菜单不存在");
        }
        return menu;
    }

    private void requireMenuParent(long parentId, Long currentId) {
        SysMenu parent = requireMenu(parentId);
        if ("F".equals(parent.getMenuType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "按钮不能作为上级菜单");
        }
        Long next = parentId;
        while (next != null) {
            if (Objects.equals(next, currentId)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "不能移动到自己的子菜单下");
            }
            SysMenu cursor = menuMapper.selectById(next);
            next = cursor == null ? null : cursor.getParentId();
        }
    }

    private void validateMenu(SystemRequests.MenuSave request, Long currentId) {
        String menuType = request.menuType();
        String path = trim(request.path());
        String component = trim(request.component());
        String perms = trim(request.perms());
        if ("M".equals(menuType) && path == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "目录必须填写路由地址");
        }
        if ("M".equals(menuType) && component != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "目录不能填写组件路径");
        }
        if ("C".equals(menuType) && (path == null || component == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "菜单必须填写路由地址和组件路径");
        }
        if ("F".equals(menuType) && (path != null || component != null || perms == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "按钮不能填写路由或组件，且必须填写权限标识");
        }
    }

    private void applyMenu(SysMenu menu, SystemRequests.MenuSave request) {
        menu.setParentId(request.parentId());
        menu.setMenuName(request.menuName().strip());
        menu.setPath(trim(request.path()));
        menu.setComponent(trim(request.component()));
        menu.setIcon(trim(request.icon()));
        menu.setMenuType(request.menuType());
        menu.setPerms(trim(request.perms()));
        menu.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
    }

    private static List<SystemViews.MenuView> buildMenuTree(Map<Long, List<SysMenu>> children, Long parentId) {
        return children.getOrDefault(parentId, List.of()).stream()
                .map(menu -> new SystemViews.MenuView(menu.getId(), menu.getParentId(), menu.getMenuName(),
                        menu.getPath(), menu.getComponent(), menu.getIcon(), menu.getMenuType(), menu.getPerms(),
                        menu.getSortOrder(), buildMenuTree(children, menu.getId())))
                .toList();
    }

    private static void validatePassword(String password) {
        if (password == null || password.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "密码不能为空");
        }
        if (password.codePointCount(0, password.length()) < 8) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "密码至少 8 个字符");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "密码的 UTF-8 编码最多可占用 72 字节");
        }
    }

    private static List<Long> normalizeIds(List<Long> source, String label) {
        if (source == null || source.stream().anyMatch(Objects::isNull)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, label + "列表不能为空");
        }
        return List.copyOf(new LinkedHashSet<>(source));
    }

    private static boolean isAdminRole(String roleCode) {
        return "ADMIN".equals(roleCode);
    }

    private static String trim(String value) {
        return StringUtils.hasText(value) ? value.strip() : null;
    }
}
