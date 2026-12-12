package com.sleepsense.files;

import java.util.Collection;
import java.util.List;

import org.bson.types.ObjectId;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface FileRepository extends MongoRepository<FileDocument, ObjectId> {

    List<FileDocument> findAllByIdIn(Collection<ObjectId> ids);
}
