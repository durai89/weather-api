package com.example.weather.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@Slf4j
@RestControllerAdvice
public class WeatherApiExceptionHandler extends ResponseEntityExceptionHandler {

  @ExceptionHandler(BadRequestException.class)
  public ProblemDetail badRequest(BadRequestException e) {
    log.info("Bad request: {}", e.getMessage());
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
  }

  @ExceptionHandler(SensorNotFoundException.class)
  public ProblemDetail sensorNotFound(SensorNotFoundException e) {
    log.info("Not found: {}", e.getMessage());
    return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
  }

  @ExceptionHandler(SensorAlreadyRegisteredException.class)
  public ProblemDetail sensorAlreadyRegistered(SensorAlreadyRegisteredException e) {
    log.info("Conflict: {}", e.getMessage());
    return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
  }

  @ExceptionHandler(RuntimeException.class)
  public ResponseEntity<ProblemDetail> unexpected(RuntimeException e) {
    log.error("Unexpected error", e);
    return ResponseEntity.internalServerError()
        .body(ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error"));
  }
}
