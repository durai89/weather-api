package com.example.weather.controller;

import com.example.weather.model.SensorRegistrationRequest;
import com.example.weather.service.SensorService;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/weather/v1/sensors")
@RequiredArgsConstructor
public class SensorController {

  private final SensorService service;

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  public void register(@RequestBody SensorRegistrationRequest request) {
    service.register(request.getSensorId());
  }
}
