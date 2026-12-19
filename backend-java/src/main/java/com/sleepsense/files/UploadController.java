package com.sleepsense.files;

import java.security.Principal;

import com.sleepsense.common.web.CurrentUser;
import com.sleepsense.files.dto.UploadResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class UploadController {

    private final FileService fileService;

    public UploadController(FileService fileService) {
        this.fileService = fileService;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UploadResponse upload(@RequestPart(value = "file", required = false) MultipartFile file,
                                 Principal principal) {
        return fileService.upload(CurrentUser.id(principal), file);
    }
}
