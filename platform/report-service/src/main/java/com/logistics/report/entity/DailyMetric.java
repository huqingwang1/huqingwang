package com.logistics.report.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 每日物流指标（由 MQ 事件实时累计）。
 */
@Getter
@Setter
@Entity
@Table(name = "t_daily_metric")
public class DailyMetric {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 统计日期 */
    @Column(unique = true)
    private LocalDate statDate;

    /** 当日运单总数 */
    private long waybillCount = 0;

    /** 当日异常件数 */
    private long exceptionCount = 0;

    /** 当日签收数 */
    private long signedCount = 0;

    /** 当日客诉数 */
    private long complaintCount = 0;

    /** 平均时效（小时，演示累计） */
    private double avgHours = 0.0;
}
