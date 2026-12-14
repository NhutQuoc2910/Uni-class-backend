package vn.edu.uit.edulens.repository;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.dto.response.admin.AdminSearchItem;

@Repository
@RequiredArgsConstructor
public class AdminSearchRepository {
    private final JdbcTemplate jdbc;

    // Apply exactly the same folding to the bound keyword and each searchable field.
    private static String fold(String expression) {
        return "translate(regexp_replace(normalize(lower(" + expression
                + "), NFD), '[\u0300-\u036f]', '', 'g'), 'đ', 'd')";
    }

    private static final String SEARCH = """
            with keyword as (select %s as q),
            candidates(kind, id, title, subtitle, codes, name, class_code, class_name, opened) as (
                select 'USER', id, full_name, email, array[email, student_id, lecturer_id],
                       full_name, null::text, null::text, null::timestamptz
                from users where role in ('ROLE_STUDENT', 'ROLE_LECTURER') and archived_at is null
                union all
                select 'CLASS', id, name, concat_ws(' · ', code, semester), array[code],
                       name, null, null, null
                from classes
                union all
                select 'ASSIGNMENT', a.id, a.title, concat_ws(' · ', c.code, c.semester),
                       null, a.title, c.code, c.name, null
                from assignments a join classes c on c.id = a.class_id
                union all
                select case when upper(trim(m.file_type)) in ('ANNOUNCEMENT', 'URGENT_ANNOUNCEMENT')
                            then 'ANNOUNCEMENT' else 'MATERIAL' end,
                       m.id, m.title, concat_ws(' · ', c.code, c.semester), null, m.title, c.code, c.name, null
                from materials m join classes c on c.id = m.class_id
                union all
                select 'SESSION', s.id, c.code, concat_ws(' · ', c.semester,
                       to_char(s.created_at at time zone 'Asia/Ho_Chi_Minh', 'DD/MM/YYYY HH24:MI'),
                       case when s.status = 'OPEN' then 'Đang mở' else 'Đã chốt' end),
                       null, null, c.code, c.name, s.created_at
                from attendance_sessions s join classes c on c.id = s.class_id
            )
            select kind, id, title, subtitle
            from candidates cross join keyword
            cross join lateral (
                select min(case
                    when field_kind = 'class' then 4
                    when normalized = q then case when field_kind = 'code' then 0 else 1 end
                    when starts_with(normalized, q) then 2 else 3 end) as rank
                from (
                    select unnest(codes) as value, 'code' as field_kind
                    union all select name, 'name'
                    union all select class_code, 'class'
                    union all select class_name, 'class'
                ) fields
                cross join lateral (select %s as normalized) folded
                where strpos(normalized, q) > 0 and q <> ''
            ) score
            where rank is not null
            order by rank, kind, opened desc nulls last, title, id
            limit 12
            """.formatted(fold("cast(? as text)"), fold("value"));

    public List<AdminSearchItem> search(String raw) {
        String q = raw.strip();
        if (q.codePointCount(0, q.length()) < 2) return List.of();
        return jdbc.query(SEARCH, (rs, row) -> new AdminSearchItem(
                AdminSearchItem.Type.valueOf(rs.getString("kind")), rs.getObject("id", UUID.class),
                rs.getString("title"), rs.getString("subtitle")), q);
    }
}
