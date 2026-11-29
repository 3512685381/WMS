package com.yinhui.springboot.system.controller;

import com.yinhui.springboot.common.result.Result;
import com.yinhui.springboot.common.security.CurrentUser;
import com.yinhui.springboot.system.dto.SystemRequests;
import com.yinhui.springboot.system.dto.SystemViews;
import com.yinhui.springboot.system.service.SystemAdminService;
import jakarta.validation.Valid;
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
@RequestMapping("/api/sys/roles")
public class SysRoleController {

    private final SystemAdminService systemService;

    public SysRoleController(SystemAdminService systemService) {
        this.systemService = systemService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('sys:role:list')")
    public Result<List<SystemViews.RoleView>> list() {
        return Result.success(systemService.roles());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('sys:role:add')")
    public Result<Long> create(@Valid @RequestBody SystemRequests.RoleSave request,
            @AuthenticationPrincipal CurrentUser principal) {
        return Result.success(systemService.createRole(request, principal.user().id()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:role:edit')")
    public Result<Void> update(@PathVariable long id, @Valid @RequestBody SystemRequests.RoleSave request,
            @AuthenticationPrincipal CurrentUser principal) {
        systemService.updateRole(id, request, principal.user().id());
        return Result.success(null);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:role:remove')")
    public Result<Void> delete(@PathVariable long id) {
        systemService.deleteRole(id);
        return Result.success(null);
    }

    @GetMapping("/{id}/menus")
    @PreAuthorize("hasAuthority('sys:role:menus')")
    public Result<List<Long>> menus(@PathVariable long id) {
        return Result.success(systemService.roleMenus(id));
    }

    @PutMapping("/{id}/menus")
    @PreAuthorize("hasAuthority('sys:role:menus')")
    public Result<Void> assignMenus(@PathVariable long id,
            @Valid @RequestBody SystemRequests.RoleMenuAssign request,
            @AuthenticationPrincipal CurrentUser principal) {
        systemService.assignMenus(id, request, principal.user().id());
        return Result.success(null);
    }
}
