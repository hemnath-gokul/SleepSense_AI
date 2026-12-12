package com.sleepsense.files;

import java.security.Principal;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.web.LegacyAccess;
import com.sleepsense.files.dto.CreateFileRequest;
import com.sleepsense.files.dto.CreateFileResponse;
import com.sleepsense.files.dto.DeleteFileRequest;
import com.sleepsense.common.dto.MessageResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/files")
public class FileController {

    private final FileService fileService;
    private final AppProperties properties;

    /** Constructor used by standalone controller tests. */
    public FileController(FileService fileService) {
        this(fileService, null);
    }

    @Autowired
    public FileController(FileService fileService, AppProperties properties) {
        this.fileService = fileService;
        this.properties = properties;
    }

    @PostMapping("/create")
    public ResponseEntity<CreateFileResponse> create(@RequestBody(required = false) CreateFileRequest request,
                                                     Principal principal) {
        CreateFileRequest body = request == null
                ? new CreateFileRequest(null, null, null, null, null)
                : request;
        requireOwner(body.userId(), principal);
        return ResponseEntity.status(HttpStatus.CREATED).body(fileService.create(body));
    }

    @PostMapping("/delete")
    public MessageResponse delete(@RequestBody(required = false) DeleteFileRequest request,
                                  Principal principal) {
        DeleteFileRequest body = request == null
                ? new DeleteFileRequest(null, null)
                : request;
        requireOwner(body.userId(), principal);
        return fileService.delete(body);
    }

    private void requireOwner(String userId, Principal principal) {
        if (properties != null && properties.security().legacyAuthRequired()) {
            LegacyAccess.requireSameUser(principal, userId);
        }
    }
}
