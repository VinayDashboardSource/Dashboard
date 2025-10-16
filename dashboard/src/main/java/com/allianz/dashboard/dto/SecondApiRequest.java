package com.allianz.dashboard.dto;

public class SecondApiRequest {
	 private String auth;
	   private String reference;
	   public SecondApiRequest(String auth, String reference) {
	       this.auth = auth;
	       this.reference = reference;
	   }
	   public String getAuth() { return auth; }
	   public String getReference() { return reference; }

}
