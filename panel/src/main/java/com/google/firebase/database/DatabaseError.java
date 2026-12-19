package com.google.firebase.database;

public class DatabaseError {
    private final String msg;
    public DatabaseError(String m) { msg = m; }
    public String getMessage() { return msg; }
}
