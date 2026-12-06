package com.twitterhub.repository;

import com.twitterhub.entity.FeedGroup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FeedGroupRepository extends JpaRepository<FeedGroup, Long> {
    Optional<FeedGroup> findBySlug(String slug);
    List<FeedGroup> findByEnabledTrueOrderByIdAsc();
}
