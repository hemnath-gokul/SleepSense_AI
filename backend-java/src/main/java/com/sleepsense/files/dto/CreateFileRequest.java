package com.sleepsense.files.dto;

import java.util.List;

public record CreateFileRequest(String userId,
                                String path,
                                String report,
                                String sleepRating,
                                List<Integer> predictions) {
}
