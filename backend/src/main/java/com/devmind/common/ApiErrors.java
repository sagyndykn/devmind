package com.devmind.common;

import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiErrors {
  public static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource does not exist.");
  }

  public static ResponseStatusException invalid(String detail) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
  }

  @ExceptionHandler(EmptyResultDataAccessException.class)
  ProblemDetail absent() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Resource does not exist.");
  }

  @ExceptionHandler({
    DataIntegrityViolationException.class,
    OptimisticLockingFailureException.class
  })
  ProblemDetail conflict() {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.CONFLICT, "Duplicate content or concurrent change. Refresh the workspace.");
  }
}
