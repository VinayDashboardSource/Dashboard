package com.allianz.dashboard.dto;

public class FirstApiResponse {
	 private String token;   // rename fields to match your JSON
	   private String jobId;   // e.g., "jobId", "id", etc.
	   public String getToken() { return token; }
	   public void setToken(String token) { this.token = token; }
	   public String getJobId() { return jobId; }
	   public void setJobId(String jobId) { this.jobId = jobId; }

}
