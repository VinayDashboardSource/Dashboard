package com.allianz.dashboard;

import org.springframework.beans.factory.annotation.Value;
//import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
//import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.allianz.dashboard.dto.ReportData;

import java.util.*;

@RestController
public class ApiController {
   private final ExternalApiService service;
   public ApiController(ExternalApiService service) { this.service = service; }
   // Example: /run-and-get-output?jobId=23ee26a2-c2f0-48af-a8e0-158d43364835
   @Value("${rundeck.jobUuid}")   private String jobUuid;      // job to run
   @Value("${rundeck.jobUuid1}")   private String jobUuid1;      // job to run
   @GetMapping("/call-external-api")
   public void runAndGetOutput() {
       //return service.runJobThenFetchOutput();
       String result="";
       LinkedHashMap<String,ReportData> subJObList=new LinkedHashMap<String,ReportData>();
	try {
		result = service.runJobThenFetchOutput("first",jobUuid,0,subJObList);
		System.out.println("First JOb Result "+result);	
		//if condition will helps to checks only one run 
		//if((result!=null) && (result.contains("SKIPFOROTHJOB"))) {
		//while loop will helps for multiple runs
		if((result!=null) && (result.contains("SKIPFOROTHJOB"))) {
			String ind=result.substring(result.indexOf("^")+1);
			result = service.runJobThenFetchOutput("second",jobUuid1,0,subJObList);
			System.out.println("Second JOb Result "+result);
		}
		service.exportReportData(subJObList);
	} catch (Exception e) {
		// TODO Auto-generated catch block
		e.printStackTrace();
	}
   	System.out.println(result);
   }
}
