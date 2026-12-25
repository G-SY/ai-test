package com.aitest.platform.user.controller;

import com.aitest.platform.common.Result;
import com.aitest.platform.user.dto.AssignPermissionsRequest;
import com.aitest.platform.user.dto.CreateRoleRequest;
import com.aitest.platform.user.dto.RoleVO;
import com.aitest.platform.user.dto.UpdateRoleRequest;
import com.aitest.platform.user.service.RoleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/roles")
@RequiredArgsConstructor
public class AdminRoleController {

    private final RoleService roleService;

    @GetMapping
    @PreAuthorize("hasAnyAuthority('system:role','system:user','system:user:create','system:user:update')")
    public Result<List<RoleVO>> list() {
        return Result.ok(roleService.list());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('system:role:create')")
    public Result<RoleVO> create(@Valid @RequestBody CreateRoleRequest request) {
        return Result.ok(roleService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('system:role:update')")
    public Result<RoleVO> update(@PathVariable Long id, @Valid @RequestBody UpdateRoleRequest request) {
        return Result.ok(roleService.update(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('system:role:delete')")
    public Result<Void> delete(@PathVariable Long id) {
        roleService.delete(id);
        return Result.ok();
    }

    @PutMapping("/{id}/permissions")
    @PreAuthorize("hasAuthority('system:role:assign')")
    public Result<RoleVO> assignPermissions(@PathVariable Long id,
                                            @Valid @RequestBody AssignPermissionsRequest request) {
        return Result.ok(roleService.assignPermissions(id, request.permissionIds()));
    }
}
