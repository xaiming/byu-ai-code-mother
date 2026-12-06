package com.xmz.byuaicodemother.controller;

import com.qcloud.cos.exception.CosClientException;
import com.xmz.byuaicodemother.cache.FeaturedAppPageCache;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.GlobalExceptionHandler;
import com.xmz.byuaicodemother.manager.CosManager;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.service.impl.UserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class UserProfileControllerTests {

    private final UserServiceImpl userService = spy(new UserServiceImpl());
    private final CosManager cosManager = mock(CosManager.class);
    private final FeaturedAppPageCache featuredCache = mock(FeaturedAppPageCache.class);
    private final MockHttpSession session = new MockHttpSession();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        User current = User.builder().id(42L).userName("原昵称").userProfile("原简介")
                .userAccount("member").userPassword("private").userRole("user").isDelete(0).build();
        session.setAttribute(UserConstant.USER_LOGIN_STATE, current);
        doReturn(current).when(userService).getById(42L);
        ReflectionTestUtils.setField(userService, "cosManager", cosManager);
        UserController controller = new UserController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "featuredAppPageCache", featuredCache);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void savesAvatarAndProfileForTheSessionUserAndReturnsRefreshedProfile() throws Exception {
        MockMultipartFile avatar = png();
        String uploaded = "https://cos.example.com/avatars/42/new.png";
        when(cosManager.uploadImage(startsWith("avatars/42/"), aryEq(avatar.getBytes()), eq("image/png")))
                .thenReturn(uploaded);
        User updated = User.builder().id(42L).userAccount("member").userName("新昵称")
                .userProfile("新简介").userAvatar(uploaded).userRole("user").isDelete(0).build();
        doAnswer(invocation -> {
            doReturn(updated).when(userService).getById(42L);
            return true;
        }).when(userService).updateById(any(User.class));

        mvc.perform(multipart("/user/profile").file(avatar).session(session)
                        .param("userName", " 新昵称 ").param("userProfile", "新简介")
                        .param("id", "99").param("userRole", "admin"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.userAvatar").value(uploaded))
                .andExpect(jsonPath("$.data.userName").value("新昵称"))
                .andExpect(jsonPath("$.data.userRole").value("user"))
                .andExpect(jsonPath("$.data.userPassword").doesNotExist());

        var captured = ArgumentCaptor.forClass(User.class);
        verify(userService).updateById(captured.capture());
        assertEquals(42L, captured.getValue().getId());
        assertEquals("新简介", captured.getValue().getUserProfile());
        assertNull(captured.getValue().getUserRole());
        assertNull(captured.getValue().getUserAccount());
        assertSame(updated, session.getAttribute(UserConstant.USER_LOGIN_STATE));
        verify(featuredCache).invalidateAfterCommit();
    }

    @Test
    void supportsClearingTheIntroWithoutUploadingAnAvatar() throws Exception {
        doReturn(true).when(userService).updateById(any(User.class));
        mvc.perform(multipart("/user/profile").session(session).param("userProfile", ""))
                .andExpect(jsonPath("$.code").value(0));
        verify(userService).updateById(argThat(user -> "".equals(user.getUserProfile())
                && user.getUserName() == null && user.getUserAvatar() == null));
        verifyNoInteractions(cosManager);
    }

    @Test
    void rejectsUnauthenticatedAndInvalidImageUploadsBeforeChangingTheProfile() throws Exception {
        mvc.perform(multipart("/user/profile").file(png()))
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_LOGIN_ERROR.getCode()));
        var invalidImage = new MockMultipartFile("avatar", "fake.png", "image/png", "not an image".getBytes());
        mvc.perform(multipart("/user/profile").file(invalidImage).session(session).param("userName", "新昵称"))
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
        verifyNoInteractions(cosManager, featuredCache);
        verify(userService, never()).updateById(any(User.class));
    }

    @Test
    void profileIsNotUpdatedWhenCosUploadFails() throws Exception {
        when(cosManager.uploadImage(anyString(), any(byte[].class), eq("image/png")))
                .thenThrow(new CosClientException("COS unavailable"));
        mvc.perform(multipart("/user/profile").file(png()).session(session).param("userName", "新昵称"))
                .andExpect(jsonPath("$.code").value(ErrorCode.OPERATION_ERROR.getCode()));
        verify(userService, never()).updateById(any(User.class));
        verifyNoInteractions(featuredCache);
    }

    @Test
    void cleansUpTheNewUploadWhenDatabaseUpdateIsRejected() throws Exception {
        when(cosManager.uploadImage(anyString(), any(byte[].class), eq("image/png")))
                .thenReturn("https://cos.example.com/avatars/42/new.png");
        doReturn(false).when(userService).updateById(any(User.class));
        mvc.perform(multipart("/user/profile").file(png()).session(session))
                .andExpect(jsonPath("$.code").value(ErrorCode.OPERATION_ERROR.getCode()));
        var key = ArgumentCaptor.forClass(String.class);
        verify(cosManager).uploadImage(key.capture(), any(byte[].class), eq("image/png"));
        verify(cosManager).deleteObject(key.getValue());
        verifyNoInteractions(featuredCache);
    }

    private static MockMultipartFile png() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        return new MockMultipartFile("avatar", "picture.png", "image/png", bytes.toByteArray());
    }
}
