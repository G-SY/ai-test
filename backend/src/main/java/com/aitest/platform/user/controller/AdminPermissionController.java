package com.aitest.platform.user.controller;

import com.aitest.platform.common.Result;
import com.aitest.platform.user.dto.CreatePermissionRequest;
import com.aitest.platform.user.dto.PermissionVO;
import com.aitest.platform.user.dto.UpdatePermissionRequest;
import com.aitest.platform.user.service.PermissionService;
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
@RequestMapping("/api/admin/permissions")
@RequiredArgsConstructor
public class AdminPermissionController {

    private final PermissionService permissionService;

    @GetMapping("/tree")
    @PreAuthorize("hasAuthority('system:permission')")
    public Result<List<PermissionVO>> tree() {
        return Result.ok(permissionService.tree());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('system:permission:create')")
    public Result<PermissionVO> create(@Valid @RequestBody CreatePermissionRequest request) {
        return Result.ok(permissionService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('system:permission:update')")
    public Result<PermissionVO> update(@PathVariable Long id,
                                       @Valid @RequestBody UpdatePermissionRequest request) {
        return Result.ok(permissionService.update(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('system:permission:delete')")
    public Result<Void> delete(@PathVariable Long id) {
        permissionService.delete(id);
        return Result.ok();
    }
}
