package com.yinhui.springboot.system.controller;

import com.yinhui.springboot.common.result.Result;
import com.yinhui.springboot.common.security.CurrentUser;
import com.yinhui.springboot.system.dto.MenuTreeNode;
import com.yinhui.springboot.system.dto.SystemRequests;
import com.yinhui.springboot.system.dto.SystemViews;
import com.yinhui.springboot.system.service.SysMenuService;
import com.yinhui.springboot.system.service.SystemAdminService;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sys/menus")
public class SysMenuController {

    private final SysMenuService menuService;
    private final SystemAdminService systemService;

    public SysMenuController(SysMenuService menuService, SystemAdminService systemService) {
        this.menuService = menuService;
        this.systemService = systemService;
    }

    @GetMapping("/my")
    public Result<List<MenuTreeNode>> myMenus(@AuthenticationPrincipal CurrentUser principal) {
        return Result.success(menuService.getMyMenuTree(principal.user().id()));
    }

    @GetMapping("/tree")
    @PreAuthorize("hasAuthority('sys:menu:list')")
    public Result<List<SystemViews.MenuView>> tree() {
        return Result.success(systemService.menuTree());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('sys:menu:add')")
    public Result<Map<String, Long>> create(@Valid @RequestBody SystemRequests.MenuSave request,
            @AuthenticationPrincipal CurrentUser principal) {
        return Result.success(Map.of("id", systemService.createMenu(request, principal.user().id())));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:menu:edit')")
    public Result<Void> update(@PathVariable long id, @Valid @RequestBody SystemRequests.MenuSave request,
            @AuthenticationPrincipal CurrentUser principal) {
        systemService.updateMenu(id, request, principal.user().id());
        return Result.success(null);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:menu:remove')")
    public Result<Void> delete(@PathVariable long id) {
        systemService.deleteMenu(id);
        return Result.success(null);
    }
}
