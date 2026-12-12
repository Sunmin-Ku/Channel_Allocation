package com.channelallocation.api;

import com.channelallocation.domain.Model.Violation;
import com.channelallocation.planning.PlanningService.StaleSnapshotException;
import com.channelallocation.simulation.PlanValidationException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.util.List;
import java.util.NoSuchElementException;

@RestControllerAdvice
public class ApiErrors {
    public record Error(String code,String message,String requestId,List<Violation> violations) {}
    private ResponseEntity<Error> error(int status,String code,String message,List<Violation> violations,HttpServletRequest request){
        return ResponseEntity.status(status).body(new Error(code,message,(String)request.getAttribute("requestId"),violations));
    }
    @ExceptionHandler(PlanValidationException.class) ResponseEntity<Error> invalid(PlanValidationException e,HttpServletRequest r){return error(422,"INVALID_PLAN",e.getMessage(),e.violations(),r);}
    @ExceptionHandler(com.channelallocation.planning.DraftRepository.VersionConflict.class)
    ResponseEntity<Error> conflict(HttpServletRequest request) {
        return error(409, "STALE_DRAFT", "A newer version is saved. Reopen the server draft before saving again.", List.of(), request);
    }
    @ExceptionHandler(StaleSnapshotException.class) ResponseEntity<Error> stale(StaleSnapshotException e,HttpServletRequest r){return error(409,"STALE_SNAPSHOT","The source snapshot changed. Reload and simulate again.",List.of(),r);}
    @ExceptionHandler(NoSuchElementException.class) ResponseEntity<Error> missing(NoSuchElementException e,HttpServletRequest r){return error(404,"NOT_FOUND",e.getMessage(),List.of(),r);}
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class}) ResponseEntity<Error> bad(Exception e,HttpServletRequest r){return error(400,"INVALID_REQUEST","Check required fields, action types and numeric values.",List.of(),r);}
    @ExceptionHandler(Exception.class) ResponseEntity<Error> unexpected(Exception e,HttpServletRequest r){LoggerFactory.getLogger(ApiErrors.class).error("Request {} failed",r.getAttribute("requestId"),e);return error(500,"INTERNAL_ERROR","The request could not be completed. Your plan has not been approved.",List.of(),r);}
}
