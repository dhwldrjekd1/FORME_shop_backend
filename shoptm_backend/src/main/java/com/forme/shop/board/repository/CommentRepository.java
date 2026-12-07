package com.forme.shop.board.repository;

import com.forme.shop.board.entity.Comment;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface CommentRepository extends JpaRepository<Comment, Long> {

    // member는 LAZY 관계인데 CommentResponseDto.from()이 매 댓글마다 member.getName()을
    // 읽어서, EntityGraph 없이는 목록 조회마다 N+1이 발생한다(BoardRepository와 같은 이유 —
    // 다른 방향에서 버그를 찾다가 발견). board는 getId()만 읽고 그 값은 FK 컬럼에서 바로 나와
    // LAZY 프록시로도 추가 쿼리 없이 구해지므로 EntityGraph에 포함하지 않는다.
    // SELECT * FROM comments WHERE board_id = ? AND is_active = true ORDER BY created_at ASC
    // 특정 게시글의 댓글 목록 오래된순 조회 (댓글은 오래된 것부터 보여줌)
    @EntityGraph(attributePaths = {"member"})
    List<Comment> findByBoardIdAndIsActiveTrueOrderByCreatedAtAsc(Long boardId);

    // SELECT * FROM comments WHERE member_id = ? AND is_active = true ORDER BY created_at DESC
    // 특정 회원이 작성한 댓글 목록 최신순 조회
    @EntityGraph(attributePaths = {"member"})
    List<Comment> findByMemberIdAndIsActiveTrueOrderByCreatedAtDesc(Long memberId);
}