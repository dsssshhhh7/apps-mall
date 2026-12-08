package cn.qiaomall;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/settlements/{id}/recheck")
class IncomeReview{
 final JdbcClient db;final JdbcTemplate batch;final TradingStatements trading;final Auth auth;final Clock clock;final ObjectMapper json;
 IncomeReview(JdbcClient db,JdbcTemplate batch,TradingStatements trading,Auth auth,Clock clock,ObjectMapper json){this.db=db;this.batch=batch;this.trading=trading;this.auth=auth;this.clock=clock;this.json=json;}
 record Original(String memberId,String kind,long points,long dueAt,boolean posted){}
 record Basis(String orderId,long beforeFen,long netFen,String status,long dueAt){}
 record Management(LocalDate startDay,LocalDate endDay,long assessedFen,long basisFen){}
 record Log(String state,long oldPoints,long newPoints,String reason,String actor,long atTime){}
 record Case(List<Basis> orders,Management management,List<Log> history){}
 record Form(@NotBlank @Size(max=60) String key,boolean cancel,@Min(0) Long points,@Min(0) Long assessedFen,@Min(0) @Max(999999999999L) Long basisFen,@NotBlank @Size(max=80) String reason){}
 private Case read(String id){
   var rows=db.sql("SELECT b.order_id,b.net_fen before_fen,o.amount_fen-COALESCE((SELECT SUM(r.amount_fen) FROM sale_refund r WHERE r.order_id=o.id AND r.completed_at IS NOT NULL),0) net_fen,o.status,o.eligible_at due_at FROM income_basis b JOIN mall_order o ON o.id=b.order_id WHERE b.approval_id=? ORDER BY b.order_id").param(id).query(Basis.class).list();
   var terms=id.startsWith("m:")?db.sql("SELECT start_day,end_day,assessed_fen,basis_fen FROM management_statement WHERE id=?").param(id.substring(2)).query(Management.class).optional().orElse(null):null;
   var history=db.sql("SELECT state,old_points,new_points,reason,actor,at_time FROM income_resolution WHERE approval_id=? ORDER BY at_time,request_key").param(id).query(Log.class).list();return new Case(rows,terms,history);
 }
 @GetMapping Case get(HttpServletRequest r,@PathVariable String id){auth.finance(r);return read(id);}
 @PostMapping @Transactional(isolation=Isolation.READ_COMMITTED)
 public void resolve(HttpServletRequest r,@PathVariable String id,@Valid @RequestBody Form form)throws JsonProcessingException{
   var actor=auth.finance(r);
   var entry=db.sql("SELECT member_id,kind,points,due_at,posted FROM income_approval WHERE id=? FOR UPDATE").param(id).query(Original.class).optional().orElseThrow(MallException::missing);
   if(db.sql("SELECT COUNT(*) FROM income_resolution WHERE approval_id=? AND request_key=?").params(id,form.key()).query(Integer.class).single()>0)return;
   String hold=db.sql("SELECT reason FROM income_hold WHERE approval_id=?").param(id).query(String.class).optional().orElse("");
   if(entry.posted()||hold.isEmpty()||hold.startsWith("已撤销"))throw MallException.bad("该笔收益没有待复核事项");
   var old=read(id);String oldBasis=json.writeValueAsString(old.orders());
   long now=clock.millis(),next=clock.instant().atZone(BusinessDay.ZONE).toLocalDate().plusDays(1).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli(),amount=0;
   if(form.cancel()){
     db.sql("UPDATE income_hold SET reason=? WHERE approval_id=?").params("已撤销 · "+form.reason(),id).update();
   }else{
     if ("SALES".equals(entry.kind())) throw MallException.bad("请先撤销原记录，再按本营业日的提成和订单来源重新登记");
     List<TradingStatements.SaleBasis> valid;
     if(old.management()!=null){
       var m=old.management();long basis=form.basisFen()==null?m.basisFen():form.basisFen();
       var f=new TradingStatements.ManagementForm(id.substring(2),entry.memberId(),m.startDay(),m.endDay(),form.assessedFen(),basis,form.reason());
       valid=trading.sources(f);var a=trading.assess(f,valid);amount=a.points();next=a.dueAt();
       if(amount<=0)throw MallException.bad("本次不达标，请选择撤销核定");
       db.sql("UPDATE management_statement SET net_fen=?,assessed_fen=?,basis_fen=?,rank_name=?,rate=?,amount_fen=?,points=?,reason=?,actor=? WHERE id=?").params(a.netFen(),a.assessedFen(),basis,a.rankName(),a.rate(),a.amountFen(),amount,form.reason(),actor.name(),f.requestKey()).update();
        trading.setManagementAssessment(f.requestKey(), form.assessedFen());
     }else{
       if(form.points()==null||form.points()<1||form.points()>1000000)throw MallException.bad("请填写重新核定的可兑换积分");
       valid=old.orders().stream().filter(b->Set.of("PAID","SHIPPED","DONE").contains(b.status())&&b.netFen()>0).map(b->new TradingStatements.SaleBasis(b.orderId(),b.netFen(),b.dueAt())).toList();
       if(valid.isEmpty())throw MallException.bad("没有有效来源订单，请撤销核定");amount=form.points();
       next=Math.max(next,valid.stream().mapToLong(TradingStatements.SaleBasis::dueAt).max().orElse(0));
     }
     db.sql("DELETE FROM income_basis WHERE approval_id=?").param(id).update();
     batch.batchUpdate("INSERT INTO income_basis VALUES(?,?,?)",valid,400,(ps,b)->{ps.setString(1,id);ps.setString(2,b.orderId());ps.setLong(3,b.netFen());});
     db.sql("UPDATE income_approval SET points=?,due_at=?,reason=?,actor=? WHERE id=?").params(amount,next,form.reason(),actor.name(),id).update();
     db.sql("DELETE FROM income_hold WHERE approval_id=?").param(id).update();
   }
   db.sql("INSERT INTO income_resolution VALUES(?,?,?,?,?,?,?,?,?,?,?)").params(id,form.key(),form.cancel()?"VOID":"RECHECKED",entry.points(),amount,entry.dueAt(),form.cancel()?null:next,oldBasis,form.reason(),actor.name(),now).update();
 }
}
