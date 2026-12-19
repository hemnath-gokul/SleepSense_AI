package com.sleepsense.user;

import java.util.ArrayList;
import java.util.List;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Mirrors the legacy Mongoose {@code users} collection. {@code files} stores
 * ObjectId references in the same order the user added them.
 */
@Document(collection = "users")
public class UserDocument {

    @Id
    private ObjectId id;
    private String name;
    private String email;
    private String password;
    private List<ObjectId> files = new ArrayList<>();

    public ObjectId getId() {
        return id;
    }

    public void setId(ObjectId id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public List<ObjectId> getFiles() {
        return files;
    }

    public void setFiles(List<ObjectId> files) {
        this.files = files;
    }
}
