package com.realtime_monitoring_dashboard.backend.repository;

public interface MetricTrendView {

    Long getDiskSamples();

    Double getDiskSlope();

    Double getDiskIntercept();

    Double getDiskR2();

    Double getDiskFirst();

    Double getDiskLast();

    Long getRamSamples();

    Double getRamSlope();

    Double getRamIntercept();

    Double getRamR2();

    Double getRamFirst();

    Double getRamLast();
}
