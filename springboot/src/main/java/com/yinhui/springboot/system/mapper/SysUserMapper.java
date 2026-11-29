package com.yinhui.springboot.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yinhui.springboot.system.entity.SysUser;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("""
            SELECT COUNT(DISTINCT u.id)
            FROM sys_user u
            JOIN sys_user_role ur ON ur.user_id = u.id AND ur.is_deleted = 0
            JOIN sys_role r ON r.id = ur.role_id AND r.is_deleted = 0 AND r.status = 1
            WHERE u.is_deleted = 0 AND u.status = 1 AND r.role_code = 'ADMIN'
              AND (#{excludeUserId} IS NULL OR u.id <> #{excludeUserId})
            """)
    long countActiveAdminsExcludingUser(@Param("excludeUserId") Long excludeUserId);

    @Select("""
            SELECT COUNT(DISTINCT u.id)
            FROM sys_user u
            JOIN sys_user_role ur ON ur.user_id = u.id AND ur.is_deleted = 0
            JOIN sys_role r ON r.id = ur.role_id AND r.is_deleted = 0 AND r.status = 1
            WHERE u.is_deleted = 0 AND u.status = 1 AND r.role_code = 'ADMIN'
              AND (#{excludeRoleId} IS NULL OR r.id <> #{excludeRoleId})
            """)
    long countActiveAdminsExcludingRole(@Param("excludeRoleId") Long excludeRoleId);
}
