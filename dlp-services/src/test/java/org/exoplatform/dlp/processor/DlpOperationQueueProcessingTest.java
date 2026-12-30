/*
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.dlp.processor;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.dlp.connector.DlpServiceConnector;
import org.exoplatform.dlp.dao.DlpOperationDAO;
import org.exoplatform.dlp.domain.DlpOperation;
import org.exoplatform.dlp.processor.impl.DlpOperationProcessorImpl;

/**
 * Processing of the DLP queue against the queue table
 */
@RunWith(MockitoJUnitRunner.class)
public class DlpOperationQueueProcessingTest {

  private DlpOperationDAO           dlpOperationDAO;

  private DlpOperationProcessorImpl dlpOperationProcessor;

  @Mock
  private DlpServiceConnector       fileConnector;

  @Mock
  private DlpServiceConnector       activityConnector;

  @Before
  public void setUp() {
    PortalContainer container = PortalContainer.getInstance();
    ExoContainerContext.setCurrentContainer(container);
    dlpOperationDAO = container.getComponentInstanceOfType(DlpOperationDAO.class);
    RequestLifeCycle.begin(container);
    dlpOperationDAO.deleteAll();

    when(fileConnector.getType()).thenReturn("file");
    lenient().when(activityConnector.getType()).thenReturn("activity");
    dlpOperationProcessor = new DlpOperationProcessorImpl(dlpOperationDAO);
    dlpOperationProcessor.addConnector(fileConnector);
    dlpOperationProcessor.start();
  }

  @After
  public void tearDown() {
    dlpOperationDAO.deleteAll();
    RequestLifeCycle.end();
  }

  @Test
  public void testFileQueuedSeveralTimesIsScannedOnceByExecution() {
    // Given
    queue("file", "1");
    queue("file", "1");
    Long lastOperationId = queue("file", "1");
    when(fileConnector.processItem("1")).thenReturn(true);

    // When
    dlpOperationProcessor.process();

    // Then
    verify(fileConnector, times(1)).processItem("1");
    assertQueue(lastOperationId);

    // When
    dlpOperationProcessor.process();

    // Then
    verify(fileConnector, times(2)).processItem("1");
    assertQueue();
  }

  @Test
  public void testEachFileOfEachConnectorIsScanned() {
    // Given
    dlpOperationProcessor.addConnector(activityConnector);
    queue("file", "1");
    queue("activity", "1");
    queue("file", "2");
    Long lastOperationId = queue("file", "1");
    when(fileConnector.processItem("1")).thenReturn(true);
    when(fileConnector.processItem("2")).thenReturn(true);
    when(activityConnector.processItem("1")).thenReturn(true);

    // When
    dlpOperationProcessor.process();

    // Then
    verify(fileConnector, times(1)).processItem("1");
    verify(fileConnector, times(1)).processItem("2");
    verify(activityConnector, times(1)).processItem("1");
    assertQueue(lastOperationId);
  }

  @Test
  public void testOperationQueuedDuringTheScanIsProcessed() {
    // Given
    queue("file", "1");
    Long secondOperationId = queue("file", "1");
    when(fileConnector.processItem("1")).thenAnswer(invocation -> {
      queue("file", "1");
      return true;
    }).thenReturn(true);

    // When
    dlpOperationProcessor.process();

    // Then: the operation added during the scan is processed by the next bulk
    verify(fileConnector, times(2)).processItem("1");
    assertQueue(secondOperationId);
  }

  @Test
  public void testOperationsOfFileStayingInQueueAreAllKept() {
    // Given
    Long firstOperationId = queue("file", "1");
    queue("file", "2");
    Long thirdOperationId = queue("file", "1");
    when(fileConnector.processItem("1")).thenReturn(false);
    when(fileConnector.processItem("2")).thenReturn(true);

    // When
    dlpOperationProcessor.process();

    // Then
    verify(fileConnector, times(1)).processItem("1");
    verify(fileConnector, times(1)).processItem("2");
    assertQueue(firstOperationId, thirdOperationId);
  }

  @Test
  public void testOperationsOfFailedScanAreKept() {
    // Given
    Long firstOperationId = queue("file", "1");
    Long secondOperationId = queue("file", "1");
    doThrow(new IllegalStateException("Fake error")).when(fileConnector).processItem("1");

    // When
    dlpOperationProcessor.process();

    // Then
    verify(fileConnector, times(1)).processItem("1");
    assertQueue(firstOperationId, secondOperationId);
  }

  @Test
  public void testQueueLargerThanABulkIsReadEntirely() {
    // Given
    dlpOperationProcessor.setBatchNumber(2);
    Long firstOperationId = queue("file", "3");
    Long secondOperationId = queue("file", "3");
    queue("file", "1");
    Long fourthOperationId = queue("file", "1");
    queue("file", "2");
    when(fileConnector.processItem("1")).thenReturn(true);
    when(fileConnector.processItem("2")).thenReturn(true);
    when(fileConnector.processItem("3")).thenReturn(false);

    // When
    dlpOperationProcessor.process();

    // Then
    verify(fileConnector, times(1)).processItem("1");
    verify(fileConnector, times(1)).processItem("2");
    verify(fileConnector, times(1)).processItem("3");
    assertQueue(firstOperationId, secondOperationId, fourthOperationId);
  }

  private Long queue(String connectorName, String entityId) {
    return dlpOperationDAO.create(new DlpOperation(entityId, connectorName)).getId();
  }

  private void assertQueue(Long... operationIds) {
    List<Long> queuedIds = dlpOperationDAO.findAllFirstWithOffset(0, 100)
                                          .stream()
                                          .map(DlpOperation::getId)
                                          .collect(Collectors.toList());
    assertEquals(Arrays.asList(operationIds), queuedIds);
  }

}
