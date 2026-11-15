package com.xmz.byuaicodemother.service.impl;

import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserServiceLoginStateTests {
    @Test
    void returnsLatestAvatarAndRoleInsteadOfSessionSnapshot() {
        UserServiceImpl service = spy(new UserServiceImpl());
        MockHttpServletRequest request = new MockHttpServletRequest();
        User cached = User.builder().id(1L).userAvatar("https://example.com/old.png")
                .userRole("admin").build();
        User latest = User.builder().id(1L).userAvatar("https://example.com/new.png")
                .userName("新昵称").userRole("user").isDelete(0).build();
        request.getSession().setAttribute(UserConstant.USER_LOGIN_STATE, cached);
        doReturn(latest).when(service).getById(1L);

        User result = service.getLoginUser(request);

        assertSame(latest, result);
        assertEquals("https://example.com/new.png", result.getUserAvatar());
        assertEquals("user", result.getUserRole());
        assertSame(latest, request.getSession().getAttribute(UserConstant.USER_LOGIN_STATE));
    }

    @Test
    void deletedAccountClearsSession() {
        UserServiceImpl service = spy(new UserServiceImpl());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute(UserConstant.USER_LOGIN_STATE, User.builder().id(1L).build());
        doReturn(User.builder().id(1L).isDelete(1).build()).when(service).getById(1L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.getLoginUser(request));

        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
        assertNull(request.getSession().getAttribute(UserConstant.USER_LOGIN_STATE));
    }

    @Test
    void missingAccountClearsSession() {
        UserServiceImpl service = spy(new UserServiceImpl());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute(UserConstant.USER_LOGIN_STATE, User.builder().id(1L).build());
        doReturn(null).when(service).getById(1L);

        assertThrows(BusinessException.class, () -> service.getLoginUser(request));
        assertNull(request.getSession().getAttribute(UserConstant.USER_LOGIN_STATE));
    }

    @Test
    void unauthenticatedRequestUsesNotLoginCode() {
        UserServiceImpl service = new UserServiceImpl();
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.getLoginUser(new MockHttpServletRequest()));
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
    }
}
