package com.allianz.dashboard;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "DASHBOARD_DATA")
public class DashboardEntity {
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
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private int run_id;
	@Column
	private String admin_system;
	@Column
	private String cycle_date;
	@Column
	private String job_stream_name;
	@Column
	private String job_step_name;
	@Column
	private String job_start_date;
	@Column
	private String job_end_date;
	@Column
	private String duration;
	@Column
	private String status;
	@Column
	private String failure_detail;
	@Column(name = "LoadedFilename" )
	private String loadedFilename;

}
