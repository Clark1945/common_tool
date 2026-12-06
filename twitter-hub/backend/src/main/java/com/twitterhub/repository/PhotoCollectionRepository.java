package com.twitterhub.repository;

import com.twitterhub.entity.PhotoCollection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PhotoCollectionRepository extends JpaRepository<PhotoCollection, Long> {
    Optional<PhotoCollection> findBySlug(String slug);
    List<PhotoCollection> findByEnabledTrueOrderByIdAsc();
}
