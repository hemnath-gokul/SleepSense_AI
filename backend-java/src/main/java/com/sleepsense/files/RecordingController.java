package com.sleepsense.files;

import java.security.Principal;
import java.util.List;

import com.sleepsense.common.web.CurrentUser;
import com.sleepsense.files.dto.UnfinishedDeletionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/recordings")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Recordings", description = "Owner-scoped recording files")
public class RecordingController {

    private final FileService fileService;

    public RecordingController(FileService fileService) {
        this.fileService = fileService;
    }

    @GetMapping("/unfinished-deletions")
    @Operation(summary = "List the caller's deletions that have not finished; send /files/delete again for each")
    public ResponseEntity<List<UnfinishedDeletionResponse>> unfinishedDeletions(Principal principal) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(fileService.unfinishedDeletionsFor(CurrentUser.id(principal)));
    }

    @GetMapping("/{id}/file")
    @Operation(summary = "Download the caller's original recording")
    public ResponseEntity<Resource> download(Principal principal, @PathVariable String id) {
        StoredFile file = fileService.open(CurrentUser.id(principal), id);
        // The id was parsed as an ObjectId above, so the name holds no client text.
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("recording-" + id + file.extension())
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(file.size())
                .body(new InputStreamResource(file.content()));
    }
}
