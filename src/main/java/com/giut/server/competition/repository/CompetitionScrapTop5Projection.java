package com.giut.server.competition.repository;

/** Current scrap count and caller's scrap count for one competition. */
public interface CompetitionScrapTop5Projection {
    Long getCompetitionId();
    Long getScrapCount();
    Long getMyScrapCount();
}
