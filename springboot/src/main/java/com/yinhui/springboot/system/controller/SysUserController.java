package com.yinhui.springboot.system.controller;

import com.yinhui.springboot.common.result.Result;
import com.yinhui.springboot.common.security.CurrentUser;
import com.yinhui.springboot.system.dto.SystemRequests;
import com.yinhui.springboot.system.dto.SystemViews;
import com.yinhui.springboot.system.service.SystemAdminService;
import com.yinhui.springboot.wms.dto.PageResult;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sys/users")
public class SysUserController {

    private final SystemAdminService systemService;

    public SysUserController(SystemAdminService systemService) {
        this.systemService = systemService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('sys:user:list')")
    public Result<PageResult<SystemViews.UserView>> list(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status, @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        return Result.success(systemService.users(keyword, status, PageResult.safePage(page),
                PageResult.safeSize(size)));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('sys:user:add')")
    public Result<Map<String, Long>> create(@Valid @RequestBody SystemRequests.UserCreate request,
            @AuthenticationPrincipal CurrentUser principal) {
        return Result.success(Map.of("id", systemService.createUser(request, principal.user().id())));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:user:edit')")
    public Result<Void> update(@PathVariable long id, @Valid @RequestBody SystemRequests.UserUpdate request,
            @AuthenticationPrincipal CurrentUser principal) {
        systemService.updateUser(id, request, principal.user().id());
        return Result.success(null);
    }

    @PutMapping("/{id}/roles")
    @PreAuthorize("hasAuthority('sys:user:roles')")
    public Result<Void> assignRoles(@PathVariable long id,
            @Valid @RequestBody SystemRequests.UserRoleAssign request,
            @AuthenticationPrincipal CurrentUser principal) {
        systemService.assignRoles(id, request, principal.user().id());
        return Result.success(null);
    }

    @PutMapping("/{id}/password")
    @PreAuthorize("hasAuthority('sys:user:password')")
    public Result<Void> resetPassword(@PathVariable long id,
            @Valid @RequestBody SystemRequests.PasswordReset request) {
        systemService.resetPassword(id, request);
        return Result.success(null);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:user:remove')")
    public Result<Void> delete(@PathVariable long id, @AuthenticationPrincipal CurrentUser principal) {
        systemService.deleteUser(id, principal.user().id());
        return Result.success(null);
    }
}
