package com.sleepsense.analysis.ml;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MlReportResponse(@JsonProperty("sleep_report") String sleepReport) {
}
