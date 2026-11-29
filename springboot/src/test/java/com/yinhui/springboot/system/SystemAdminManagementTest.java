package com.yinhui.springboot.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yinhui.springboot.common.exception.ApiException;
import com.yinhui.springboot.system.dto.LoginRequest;
import com.yinhui.springboot.system.dto.SystemRequests;
import com.yinhui.springboot.system.service.AuthService;
import com.yinhui.springboot.system.service.SystemAdminService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SystemAdminManagementTest {

    @Autowired
    private SystemAdminService systemService;
    @Autowired
    private AuthService authService;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void createsUserAndResetPasswordStoresBcrypt() {
        long userId = systemService.createUser(new SystemRequests.UserCreate(
                "p1.user", "InitialPass@2026", "P1 测试用户", null, 1, List.of(2L)), 1L);

        systemService.resetPassword(userId, new SystemRequests.PasswordReset("ResetPass@2026"));
        var response = authService.login(new LoginRequest("p1.user", "ResetPass@2026"));

        assertThat(response.user().id()).isEqualTo(userId);
        assertThat(response.user().roles()).containsExactly("OPERATOR");
    }

    @Test
    void protectsLastEnabledAdminAndCurrentAccount() {
        assertThatThrownBy(() -> systemService.updateUser(1L,
                new SystemRequests.UserUpdate("仓储管理员", null, 0), 2L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("至少需要保留一个启用的管理员账号");

        assertThatThrownBy(() -> systemService.deleteUser(1L, 1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("不能删除当前登录账号");

        assertThatThrownBy(() -> systemService.deleteUser(1L, 2L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("至少需要保留一个启用的管理员账号");
    }

    @Test
    void rejectsDeletingRoleOrMenuThatIsStillReferenced() {
        assertThatThrownBy(() -> systemService.deleteRole(2L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("角色已分配给用户");

        assertThatThrownBy(() -> systemService.deleteMenu(1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("菜单已授权给角色");
    }
}
