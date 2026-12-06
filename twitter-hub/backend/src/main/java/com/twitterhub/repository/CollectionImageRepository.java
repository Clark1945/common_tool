package com.twitterhub.repository;

import com.twitterhub.entity.DownloadStatus;
import com.twitterhub.entity.CollectionImage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface CollectionImageRepository extends JpaRepository<CollectionImage, Long> {
    List<CollectionImage> findByCollectionIdAndTweetIdIn(Long collectionId, java.util.Collection<String> tweetIds);
    List<CollectionImage> findByTweetIdIn(java.util.Collection<String> tweetIds);
    Page<CollectionImage> findByCollectionIdAndDownloadStatus(Long collectionId, DownloadStatus status, Pageable pageable);

    /**
     * 文字搜尋用的條件(內文子字串、大小寫不分)。q 是已經跳脫過的字串(用 '!' 當跳脫字元，見 CollectionController.likeEscape)，
     * 空字串 = 不限。
     */
    String TEXT_MATCH = "(:q = '' or lower(cast(i.text as string)) like lower(concat('%', :q, '%')) escape '!')";

    /** 相簿內搜尋(圖片牆)：內文含 q 的圖片，排序由 Pageable 決定。 */
    @Query(value = "select i from CollectionImage i where i.collection.id = :cid and i.downloadStatus = :status and " + TEXT_MATCH,
            countQuery = "select count(i) from CollectionImage i where i.collection.id = :cid and i.downloadStatus = :status and " + TEXT_MATCH)
    Page<CollectionImage> searchImages(@Param("cid") Long cid, @Param("status") DownloadStatus status,
                                       @Param("q") String q, Pageable pageable);

    /** 以貼文為單位翻頁(貼文瀏覽模式)：回傳這一頁的 tweetId，依發文時間新到舊。keyword 空字串 = 不限，q 空字串 = 不限。 */
    @Query(value = "select i.tweetId from CollectionImage i where i.collection.id = :cid and i.downloadStatus = :status "
            + "and (:keyword = '' or i.matchedKeyword = :keyword) and " + TEXT_MATCH
            + " group by i.tweetId order by min(i.postedAt) desc, i.tweetId desc",
            countQuery = "select count(distinct i.tweetId) from CollectionImage i where i.collection.id = :cid "
                    + "and i.downloadStatus = :status and (:keyword = '' or i.matchedKeyword = :keyword) and " + TEXT_MATCH)
    Page<String> findTweetIdsNewest(@Param("cid") Long cid, @Param("status") DownloadStatus status,
                                    @Param("keyword") String keyword, @Param("q") String q, Pageable pageable);

    /** 同上，舊到新。 */
    @Query(value = "select i.tweetId from CollectionImage i where i.collection.id = :cid and i.downloadStatus = :status "
            + "and (:keyword = '' or i.matchedKeyword = :keyword) and " + TEXT_MATCH
            + " group by i.tweetId order by min(i.postedAt) asc, i.tweetId asc",
            countQuery = "select count(distinct i.tweetId) from CollectionImage i where i.collection.id = :cid "
                    + "and i.downloadStatus = :status and (:keyword = '' or i.matchedKeyword = :keyword) and " + TEXT_MATCH)
    Page<String> findTweetIdsOldest(@Param("cid") Long cid, @Param("status") DownloadStatus status,
                                    @Param("keyword") String keyword, @Param("q") String q, Pageable pageable);

    /** 跨相簿搜尋：內文含 q 的貼文(同一相簿內同一則算一筆)，每筆回傳 [相簿 id, tweetId]，新到舊。 */
    @Query(value = "select i.collection.id, i.tweetId from CollectionImage i where i.downloadStatus = :status and i.text is not null "
            + "and lower(cast(i.text as string)) like lower(concat('%', :q, '%')) escape '!' "
            + "group by i.collection.id, i.tweetId order by min(i.postedAt) desc, i.tweetId desc",
            countQuery = "select count(distinct concat(cast(i.collection.id as string), ':', i.tweetId)) from CollectionImage i "
                    + "where i.downloadStatus = :status and lower(cast(i.text as string)) like lower(concat('%', :q, '%')) escape '!'")
    Page<Object[]> searchPostsNewest(@Param("status") DownloadStatus status, @Param("q") String q, Pageable pageable);

    /** 同上，舊到新。 */
    @Query(value = "select i.collection.id, i.tweetId from CollectionImage i where i.downloadStatus = :status and i.text is not null "
            + "and lower(cast(i.text as string)) like lower(concat('%', :q, '%')) escape '!' "
            + "group by i.collection.id, i.tweetId order by min(i.postedAt) asc, i.tweetId asc",
            countQuery = "select count(distinct concat(cast(i.collection.id as string), ':', i.tweetId)) from CollectionImage i "
                    + "where i.downloadStatus = :status and lower(cast(i.text as string)) like lower(concat('%', :q, '%')) escape '!'")
    Page<Object[]> searchPostsOldest(@Param("status") DownloadStatus status, @Param("q") String q, Pageable pageable);

    long countByCollectionIdAndDownloadStatus(Long collectionId, DownloadStatus status);
}
