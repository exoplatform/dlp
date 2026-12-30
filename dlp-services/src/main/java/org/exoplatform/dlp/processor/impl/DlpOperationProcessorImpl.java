package org.exoplatform.dlp.processor.impl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.apache.commons.lang3.StringUtils;
import org.picocontainer.Startable;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.dlp.connector.DlpServiceConnector;
import org.exoplatform.dlp.dao.DlpOperationDAO;
import org.exoplatform.dlp.domain.DlpOperation;
import org.exoplatform.dlp.processor.DlpOperationProcessor;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

public class DlpOperationProcessorImpl extends DlpOperationProcessor implements Startable {

  private static final Log      LOGGER               = ExoLogger.getExoLogger(DlpOperationProcessorImpl.class);

  private static final Integer  BATCH_NUMBER_DEFAULT = 1000;

  private static final String   DLP_KEYWORDS         = "exo.dlp.keywords";

  private static final Context  DLP_CONTEXT          = Context.GLOBAL.id("DlpKeywords");

  private static final Scope    DLP_SCOPE            = Scope.APPLICATION.id("DlpKeywords");

  private static final String   EXO_DLP_KEYWORDS     = "exo:dlpKeywords";

  // Service
  private final DlpOperationDAO dlpOperationDAO;

  private Integer               batchNumber          = BATCH_NUMBER_DEFAULT;

  private ExecutorService       executors            = Executors.newCachedThreadPool();

  private boolean               interrupted          = false;

  private boolean               initialized          = false;

  public DlpOperationProcessorImpl(DlpOperationDAO dlpOperationDAO) {
    this.dlpOperationDAO = dlpOperationDAO;
  }

  @Override
  public void start() {
    this.initialized = true;
  }

  @Override
  public void stop() {
    executors.shutdownNow();
  }

  @Override
  public String getKeywords() {
    SettingService settingService = CommonsUtils.getService(SettingService.class);
    SettingValue<?> settingValue = settingService.get(DLP_CONTEXT, DLP_SCOPE, EXO_DLP_KEYWORDS);
    return settingValue != null ? settingValue.getValue().toString() : System.getProperty(DLP_KEYWORDS);
  }

  @Override
  public boolean hasKeywords() {
    return !StringUtils.isEmpty(getKeywords());
  }

  @Override
  public void setKeywords(String keywords) {
    SettingService settingService = CommonsUtils.getService(SettingService.class);
    settingService.set(DLP_CONTEXT, DLP_SCOPE, EXO_DLP_KEYWORDS, SettingValue.create(keywords));
  }

  @Override
  public synchronized void process() {
    if (!this.initialized) {
      LOGGER.debug("Skip Dlp queue processing until service is properly initialized");
      return;
    }
    this.interrupted = false;
    try {
      // Loop until the number of data retrieved from dlp queue is less than
      // BATCH_NUMBER (default = 1000)
      int totalProcessed = 0;
      int offset = 0;
      long total = dlpOperationDAO.count();
      while (offset < total) {
        LOGGER.debug("Process Bulk DLP operation (offset : {}, total {})", offset, total);
        int stayingQueue = processBulk(offset);
        int processedOperations = batchNumber - stayingQueue;
        if (total < batchNumber) {
          processedOperations = (int) (total - stayingQueue);
        }
        total = dlpOperationDAO.count();
        offset += stayingQueue;
        totalProcessed = totalProcessed + processedOperations;
        LOGGER.debug("DLP Operation processed : {} elements removed from queue, {} staying in queue, {} total elements in queue"
            + " after operation", processedOperations, stayingQueue, total);
      }
      if (totalProcessed == 0 && offset == 0) {
        LOGGER.debug("Dlp Operation Processor proceed {} queue elements, {} elements staying in queue", totalProcessed, offset);
      } else {
        LOGGER.info("Dlp Operation Processor proceed {} queue elements, {} elements staying in queue", totalProcessed, offset);
      }
    } catch (Exception e) {
      LOGGER.error("Error when processing bulk", e);
    } finally {
      if (this.interrupted) {
        LOGGER.debug("Dlp queue processing interruption done");
      }
    }
  }

  @Override
  public void interrupt() {
    LOGGER.debug("Dlp queue processing has been interrupted. Please wait until the service exists cleanly...");
    this.interrupted = true;
  }

  public Integer getBatchNumber() {
    return batchNumber;
  }

  public void setBatchNumber(Integer batchNumber) {
    this.batchNumber = batchNumber;
  }

  private boolean isInterrupted() {
    if (Thread.currentThread().isInterrupted()) {
      LOGGER.debug("Thread running dlp queue processing has been interrupted. Please wait until the service exists cleanly...");
      this.interrupted = true;
    }
    return this.interrupted;
  }

  private int processBulk(int offset) {

    Map<String, Map<String, List<DlpOperation>>> dlpQueueSorted = new HashMap<>();

    // Get BATCH_NUMBER (default = 1000) first dlp operations
    List<DlpOperation> dlpOperations = dlpOperationDAO.findAllFirstWithOffset(offset, batchNumber);
    LOGGER.debug("{} DLP operations found", dlpOperations.size());

    // Get all Dlp operations and order them per type and entity in map:
    // <Type, <EntityId, List<DlpOperation>>>
    for (DlpOperation dlpOperation : dlpOperations) {
      putDlpOperationInMemoryQueue(dlpOperation, dlpQueueSorted);
    }

    int nbElementsStayingInQueue = dlpOperations.size();

    // Process dlp operation
    
    for (Entry<String, Map<String, List<DlpOperation>>> dlpQueuSortedEntry : dlpQueueSorted.entrySet()) {
      DlpServiceConnector connector = getConnectors().get(dlpQueuSortedEntry.getKey());
      Map<String, List<DlpOperation>> dlpOperationsByEntity = dlpQueuSortedEntry.getValue();
      LOGGER.debug("Will proceed to DLP operation list for type {}, {} entities",
                   dlpQueuSortedEntry.getKey(),
                   dlpOperationsByEntity.size());
      // An entity is processed once, whatever the number of its operations
      for (Entry<String, List<DlpOperation>> entityEntry : dlpOperationsByEntity.entrySet()) {
        if (isInterrupted()) {
          throw new RuntimeException("Dlp queue processing interrupted");
        }
        LOGGER.debug("Call processItem for entity {}, queued by {} operations",
                     entityEntry.getKey(),
                     entityEntry.getValue().size());
        if (connector.processItem(entityEntry.getKey())) {
          nbElementsStayingInQueue -= removeProcessedOperations(entityEntry.getValue());
        }
      }
    }
    return nbElementsStayingInQueue;
  }

  /**
   * Removes from queue the operations of a processed entity. When the entity
   * was queued several times, its last operation stays in queue, for the next
   * execution to process its latest content. It stays rather than being queued
   * anew, which the loop of the current execution would read at once.
   *
   * @param dlpOperations the operations of the entity, in queue order
   * @return the number of operations removed from queue
   */
  private int removeProcessedOperations(List<DlpOperation> dlpOperations) {
    int size = dlpOperations.size();
    List<DlpOperation> removedOperations = size > 1 ? dlpOperations.subList(0, size - 1) : dlpOperations;
    removedOperations.forEach(dlpOperationDAO::delete);
    return removedOperations.size();
  }

  /**
   * Add an dlp operation to the Temporary inMemory DlpQueue
   * 
   * @param dlpOperation the operation to add to the Temporary inMemory DlpQueue
   * @param dlpQueueSorted Temporary inMemory DlpQueue
   */
  private void putDlpOperationInMemoryQueue(DlpOperation dlpOperation,
                                            Map<String, Map<String, List<DlpOperation>>> dlpQueueSorted) {
    dlpQueueSorted.computeIfAbsent(dlpOperation.getEntityType(), type -> new LinkedHashMap<>())
                  .computeIfAbsent(dlpOperation.getEntityId(), entityId -> new ArrayList<>())
                  .add(dlpOperation);
  }
}
