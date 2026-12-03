package com.forme.shop.board.service;

import com.forme.shop.board.dto.CommentRequestDto;
import com.forme.shop.board.entity.Board;
import com.forme.shop.board.entity.Comment;
import com.forme.shop.board.repository.CommentRepository;
import com.forme.shop.member.entity.Member;
import com.forme.shop.member.service.MemberService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// CommentService.updateComment 참고 — BoardService.updateBoard/QnaService.updateQna는
// "삭제(비활성화)된 글은 본인/관리자도 더 이상 수정할 수 없다"를 막고 있는데, 같은
// findSelfOrAdmin* 패턴을 쓰는 Comment에는 그 확인이 빠져 있던 문제(다른 방향에서 버그를
// 찾다가 발견)를 고친 뒤 검증. CommentRepository만 모킹한 순수 유닛 테스트(실제 DB 없음).
class CommentServiceUpdateTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(String email) {
        var auth = new UsernamePasswordAuthenticationToken(
                email, null, AuthorityUtils.createAuthorityList("ROLE_USER"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void 삭제된_댓글은_본인도_수정할_수_없다() {
        CommentRepository commentRepository = mock(CommentRepository.class);
        CommentService service = new CommentService(commentRepository, mock(MemberService.class), mock(BoardService.class));

        Member member = Member.builder().email("user@test.com").build();
        Comment comment = Comment.builder().board(Board.builder().build()).member(member).content("원래 내용").build();
        comment.setIsActive(false);
        when(commentRepository.findById(1L)).thenReturn(Optional.of(comment));

        loginAs("user@test.com");

        CommentRequestDto.Update dto = new CommentRequestDto.Update();
        dto.setContent("몰래 바꾸기");

        assertThrows(IllegalArgumentException.class, () -> service.updateComment(1L, dto));
        assertEquals("원래 내용", comment.getContent());
    }

    @Test
    void 삭제되지_않은_댓글은_본인이_정상적으로_수정할_수_있다() {
        CommentRepository commentRepository = mock(CommentRepository.class);
        CommentService service = new CommentService(commentRepository, mock(MemberService.class), mock(BoardService.class));

        Member member = Member.builder().email("user@test.com").build();
        Comment comment = Comment.builder().board(Board.builder().build()).member(member).content("원래 내용").build();
        when(commentRepository.findById(1L)).thenReturn(Optional.of(comment));

        loginAs("user@test.com");

        CommentRequestDto.Update dto = new CommentRequestDto.Update();
        dto.setContent("수정된 내용");

        service.updateComment(1L, dto);
        assertEquals("수정된 내용", comment.getContent());
    }
}
