package com.twitterhub.repository;

import com.twitterhub.entity.DictEntry;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DictEntryRepository extends JpaRepository<DictEntry, String> {
    long countByGlossaryFalse();
}
