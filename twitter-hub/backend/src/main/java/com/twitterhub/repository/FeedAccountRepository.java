package com.twitterhub.repository;

import com.twitterhub.entity.FeedAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FeedAccountRepository extends JpaRepository<FeedAccount, Long> {
    List<FeedAccount> findByGroupIdOrderByIdAsc(Long groupId);
}
