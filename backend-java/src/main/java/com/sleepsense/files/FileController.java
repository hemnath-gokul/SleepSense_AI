package com.sleepsense.files;

import java.security.Principal;

import com.sleepsense.common.web.CurrentUser;
import com.sleepsense.files.dto.CreateFileRequest;
import com.sleepsense.files.dto.CreateFileResponse;
import com.sleepsense.files.dto.DeleteFileRequest;
import com.sleepsense.common.dto.MessageResponse;
import org.bson.types.ObjectId;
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

    public FileController(FileService fileService) {
        this.fileService = fileService;
    }

    @PostMapping("/create")
    public ResponseEntity<CreateFileResponse> create(@RequestBody(required = false) CreateFileRequest request,
                                                     Principal principal) {
        CreateFileRequest body = request == null
                ? new CreateFileRequest(null, null, null, null, null)
                : request;
        ObjectId ownerId = CurrentUser.id(principal, body.userId(), "File not found");
        return ResponseEntity.status(HttpStatus.CREATED).body(fileService.create(ownerId, body));
    }

    @PostMapping("/delete")
    public MessageResponse delete(@RequestBody(required = false) DeleteFileRequest request,
                                  Principal principal) {
        DeleteFileRequest body = request == null
                ? new DeleteFileRequest(null, null)
                : request;
        ObjectId ownerId = CurrentUser.id(principal, body.userId(), "File not found");
        return fileService.delete(ownerId, body);
    }
}
