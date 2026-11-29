package com.yinhui.springboot.system.mapper;

import com.yinhui.springboot.system.entity.SysRoleMenu;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface SysRoleMenuMapper {

    @Select("""
            SELECT role_id, menu_id, created_at, updated_at, created_by, is_deleted
            FROM sys_role_menu
            WHERE role_id = #{roleId} AND menu_id = #{menuId} AND is_deleted = 0
            """)
    SysRoleMenu selectByKey(@Param("roleId") long roleId, @Param("menuId") long menuId);

    @Select("""
            SELECT menu_id
            FROM sys_role_menu
            WHERE role_id = #{roleId} AND is_deleted = 0
            ORDER BY menu_id
            """)
    List<Long> selectMenuIds(@Param("roleId") long roleId);

    @Delete("DELETE FROM sys_role_menu WHERE role_id = #{roleId}")
    int deleteByRole(@Param("roleId") long roleId);

    @Insert("""
            INSERT INTO sys_role_menu (role_id, menu_id, created_by)
            VALUES (#{roleId}, #{menuId}, #{createdBy})
            """)
    int insertGrant(@Param("roleId") long roleId, @Param("menuId") long menuId,
            @Param("createdBy") Long createdBy);
}
