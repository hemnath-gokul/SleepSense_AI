package com.sleepsense.analysis;

import com.sleepsense.analysis.dto.AnalysisDetailResponse;
import com.sleepsense.analysis.dto.AnalysisSummaryResponse;
import com.sleepsense.analysis.dto.PageResponse;
import com.sleepsense.common.error.ApiException;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Owner-scoped read model for {@code /api/v1/analyses}. The JWT subject is the
 * only source of the user id; a caller can never select another user's history
 * by supplying an id.
 */
@Service
public class AnalysisService {

    static final int MAX_PAGE_SIZE = 100;

    private final AnalysisRepository analyses;
    private final AnalysisBackfillService backfill;
    private final AnalysisMapper mapper;

    public AnalysisService(AnalysisRepository analyses,
                           AnalysisBackfillService backfill,
                           AnalysisMapper mapper) {
        this.analyses = analyses;
        this.backfill = backfill;
        this.mapper = mapper;
    }

    public PageResponse<AnalysisSummaryResponse> list(String userId, int page, int size) {
        ObjectId id = requireUserId(userId);
        validatePaging(page, size);

        // Lazily materialise any legacy recordings this user has not opened yet.
        backfill.ensureForUser(id);

        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<AnalysisSummaryResponse> result = analyses.findByUserId(id, pageable)
                .map(mapper::toSummary);
        return PageResponse.from(result);
    }

    public AnalysisDetailResponse get(String userId, String analysisId) {
        ObjectId id = requireUserId(userId);
        ObjectId analysis = parseAnalysisId(analysisId);
        backfill.ensureForUser(id);

        AnalysisDocument document = analyses.findByIdAndUserId(analysis, id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Analysis not found"));
        return mapper.toDetail(document);
    }

    static ObjectId requireUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        try {
            return new ObjectId(userId);
        } catch (IllegalArgumentException error) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
    }

    static ObjectId parseAnalysisId(String analysisId) {
        try {
            return new ObjectId(analysisId);
        } catch (IllegalArgumentException | NullPointerException error) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Analysis not found");
        }
    }

    static void validatePaging(int page, int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }
}
