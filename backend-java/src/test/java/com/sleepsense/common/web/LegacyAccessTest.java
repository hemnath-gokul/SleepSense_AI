package com.sleepsense.common.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.GlobalExceptionHandler;
import com.sleepsense.files.FileController;
import com.sleepsense.files.FileService;
import com.sleepsense.files.dto.CreateFileResponse;
import com.sleepsense.files.dto.FileResponse;
import com.sleepsense.user.UserController;
import com.sleepsense.user.UserService;
import com.sleepsense.user.dto.GetUserResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class LegacyAccessTest {

    private static final String USER_ID = "507f1f77bcf86cd799439011";

    @Test
    void fileCreateRejectsMismatchedBodyUserWhenLegacyAuthRequired() throws Exception {
        FileService files = mock(FileService.class);
        when(files.create(any())).thenReturn(new CreateFileResponse("ok",
                new FileResponse("f", "/uploads/x.pt", "r", List.of(), null, null, null)));
        MockMvc mvc = mvc(new FileController(files, hardened()));

        mvc.perform(post("/files/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .principal(new UsernamePasswordAuthenticationToken("someone-else", null, List.of()))
                        .content("{\"userId\":\"" + USER_ID + "\",\"path\":\"/uploads/x.pt\",\"report\":\"r\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void fileCreateAcceptsMatchingUserWhenLegacyAuthRequired() throws Exception {
        FileService files = mock(FileService.class);
        when(files.create(any())).thenReturn(new CreateFileResponse("ok",
                new FileResponse("f", "/uploads/x.pt", "r", List.of(), null, null, null)));
        MockMvc mvc = mvc(new FileController(files, hardened()));

        mvc.perform(post("/files/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .principal(new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()))
                        .content("{\"userId\":\"" + USER_ID + "\",\"path\":\"/uploads/x.pt\",\"report\":\"r\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void getUserRejectsMismatchedBodyUserWhenLegacyAuthRequired() throws Exception {
        UserService users = mock(UserService.class);
        when(users.getUser(USER_ID)).thenReturn(new GetUserResponse(null));
        MockMvc mvc = mvc(new UserController(users, hardened()));

        mvc.perform(post("/user/getUser")
                        .contentType(MediaType.APPLICATION_JSON)
                        .principal(new UsernamePasswordAuthenticationToken("someone-else", null, List.of()))
                        .content("{\"userID\":\"" + USER_ID + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void legacyRoutesStayOpenWhenFlagDisabled() throws Exception {
        FileService files = mock(FileService.class);
        when(files.create(any())).thenReturn(new CreateFileResponse("ok",
                new FileResponse("f", "/uploads/x.pt", "r", List.of(), null, null, null)));
        AppProperties open = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads("uploads"),
                new AppProperties.Security("", false),
                new AppProperties.RateLimit(10, 1, 20));
        MockMvc mvc = mvc(new FileController(files, open));

        mvc.perform(post("/files/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + USER_ID + "\",\"path\":\"/uploads/x.pt\",\"report\":\"r\"}"))
                .andExpect(status().isCreated());
    }

    private static AppProperties hardened() {
        return new AppProperties(
                new AppProperties.Cors("https://sleepsense.example"),
                new AppProperties.Uploads("uploads", 64, List.of(".sseeg", ".npy", ".edf"), false),
                new AppProperties.Security("a".repeat(64), false, true, true),
                new AppProperties.RateLimit(10, 1, 20, true));
    }

    private static MockMvc mvc(Object controller) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }
}
