package com.allianz.dashboard.dto;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

public class ReportData {
	
	private int run_id;
	private String admin_system;
	private String cycle_date;
	private String job_stream_name;
	private String job_step_name;
	private String job_start_date;
	private String job_end_date;
	private String duration;
	private String status;
	private String failure_detail;
	private String loadedFilename;
	private String parentJobName;
	
	public String getParentJobName() {
		return parentJobName;
	}
	public void setParentJobName(String parentJobName) {
		this.parentJobName = parentJobName;
	}
	public int getRun_id() {
		return run_id;
	}
	public void setRun_id(int run_id) {
		this.run_id = run_id;
	}
	public String getAdmin_system() {
		return admin_system;
	}
	public void setAdmin_system(String admin_system) {
		this.admin_system = admin_system;
	}
	public String getCycle_date() {
		return cycle_date;
	}
	public void setCycle_date(String cycle_date) {
		this.cycle_date = cycle_date;
	}
	public String getJob_stream_name() {
		return job_stream_name;
	}
	public void setJob_stream_name(String job_stream_name) {
		this.job_stream_name = job_stream_name;
	}
	public String getJob_step_name() {
		return job_step_name;
	}
	public void setJob_step_name(String job_step_name) {
		this.job_step_name = job_step_name;
	}
	public String getJob_start_date() {
		return job_start_date;
	}
	public void setJob_start_date(String job_start_date) {
		this.job_start_date = job_start_date;
	}
	public String getJob_end_date() {
		return job_end_date;
	}
	public void setJob_end_date(String job_end_date) {
		this.job_end_date = job_end_date;
	}
	public String getDuration() {
		return duration;
	}
	public void setDuration(String duration) {
		this.duration = duration;
	}
	public String getStatus() {
		return status;
	}
	public void setStatus(String status) {
		this.status = status;
	}
	public String getFailure_detail() {
		return failure_detail;
	}
	public void setFailure_detail(String failure_detail) {
		this.failure_detail = failure_detail;
	}
	public String getLoadedFilename() {
		return loadedFilename;
	}
	public void setLoadedFilename(String loadedFilename) {
		this.loadedFilename = loadedFilename;
	}
	
	

}
