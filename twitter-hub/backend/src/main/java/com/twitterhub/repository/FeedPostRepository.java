package com.twitterhub.repository;

import com.twitterhub.entity.FeedPost;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface FeedPostRepository extends JpaRepository<FeedPost, Long> {

    List<FeedPost> findByAccountIdAndTweetIdIn(Long accountId, Collection<String> tweetIds);

    /** 一個組的貼文，依發文時間新到舊；accountId 為 0 = 不限帳號。 */
    @Query(value = "select p from FeedPost p join fetch p.account a where a.group.id = :gid "
            + "and (:accountId = 0L or a.id = :accountId) order by p.postedAt desc, p.id desc",
            countQuery = "select count(p) from FeedPost p where p.account.group.id = :gid "
                    + "and (:accountId = 0L or p.account.id = :accountId)")
    Page<FeedPost> findPage(@Param("gid") Long groupId, @Param("accountId") long accountId, Pageable pageable);

    @Query("select count(p) from FeedPost p where p.account.group.id = :gid")
    long countByGroup(@Param("gid") Long groupId);

    long countByAccountId(Long accountId);

    /** 一個組全部的貼文(連帳號)，每天上限的整理用。 */
    @Query("select p from FeedPost p join fetch p.account a where a.group.id = :gid order by p.postedAt desc")
    List<FeedPost> findAllByGroup(@Param("gid") Long groupId);

    /** 清理過期貼文用：發文時間早於 cutoff 的貼文，一次取一批。 */
    List<FeedPost> findTop500ByPostedAtBeforeOrderByPostedAtAsc(java.time.Instant cutoff);
}
