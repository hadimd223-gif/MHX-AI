package com.google.firebase.database;

/** Drop-in replacement: the data now comes from the MHX server (server.py), not from Firebase. */
public class FirebaseDatabase {
    private static final FirebaseDatabase I = new FirebaseDatabase();
    public static FirebaseDatabase getInstance() { return I; }
    public DatabaseReference getReference() { return new DatabaseReference(""); }
    public DatabaseReference getReference(String path) { return new DatabaseReference(path); }
}
