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
package org.exoplatform.dlp.action;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import javax.jcr.observation.Event;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.dlp.connector.FileDlpConnector;
import org.exoplatform.dlp.processor.DlpOperationProcessor;
import org.exoplatform.dlp.queue.QueueDlpService;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.ext.action.InvocationContext;
import org.exoplatform.services.jcr.impl.core.NodeImpl;
import org.exoplatform.services.jcr.impl.core.PropertyImpl;
import org.exoplatform.services.wcm.core.NodetypeConstant;

public class FileDLPActionTest {

  private MockedStatic<CommonsUtils> commonsUtils;

  private QueueDlpService            queueDlpService;

  private FileDLPAction              action;

  @Before
  public void setUp() {
    TrashService trashService = mock(TrashService.class);
    queueDlpService = mock(QueueDlpService.class);
    ExoFeatureService featureService = mock(ExoFeatureService.class);
    DlpOperationProcessor dlpOperationProcessor = mock(DlpOperationProcessor.class);
    when(featureService.isActiveFeature(DlpOperationProcessor.DLP_FEATURE)).thenReturn(true);
    when(dlpOperationProcessor.getKeywords()).thenReturn("secret");
    commonsUtils = mockStatic(CommonsUtils.class);
    commonsUtils.when(() -> CommonsUtils.getService(TrashService.class)).thenReturn(trashService);
    commonsUtils.when(() -> CommonsUtils.getService(QueueDlpService.class)).thenReturn(queueDlpService);
    commonsUtils.when(() -> CommonsUtils.getService(ExoFeatureService.class)).thenReturn(featureService);
    commonsUtils.when(() -> CommonsUtils.getService(DlpOperationProcessor.class)).thenReturn(dlpOperationProcessor);
    action = new FileDLPAction();
  }

  @After
  public void tearDown() {
    commonsUtils.close();
  }

  /**
   * A property written on a file of the quarantine, such as the drive its
   * release reads, does not queue the file: it is out of the index, and would
   * stay in the queue until its release. Mutant: the quarantine not tested
   * (the file is queued).
   */
  @Test
  public void aPropertyWrittenOnAQuarantinedFileDoesNotQueueIt() throws Exception {
    action.execute(propertyAdded("/" + FileDlpConnector.DLP_QUARANTINE_FOLDER + "/report.txt"));

    verify(queueDlpService, never()).addToQueue(FileDlpConnector.TYPE, "file-id");
  }

  /**
   * The same property written on a file of a drive queues it, as any other.
   * Mutant: every file taken as quarantined (nothing is queued).
   */
  @Test
  public void aPropertyWrittenOnAFileOfADriveQueuesIt() throws Exception {
    action.execute(propertyAdded("/Groups/spaces/team/Documents/report.txt"));

    verify(queueDlpService).addToQueue(FileDlpConnector.TYPE, "file-id");
  }

  /**
   * A node added under a file of the quarantine does not queue it either.
   * Mutant: the quarantine not tested for an added node (the file is queued).
   */
  @Test
  public void aNodeAddedInTheQuarantineDoesNotQueueIt() throws Exception {
    action.execute(nodeAdded("/" + FileDlpConnector.DLP_QUARANTINE_FOLDER + "/report.txt"));

    verify(queueDlpService, never()).addToQueue(FileDlpConnector.TYPE, "file-id");
  }

  /**
   * The same node added in a drive queues it, as any other. Mutant: every
   * added node taken as quarantined (nothing is queued).
   */
  @Test
  public void aNodeAddedInADriveQueuesIt() throws Exception {
    action.execute(nodeAdded("/Groups/spaces/team/Documents/report.txt"));

    verify(queueDlpService).addToQueue(FileDlpConnector.TYPE, "file-id");
  }

  private InvocationContext nodeAdded(String filePath) throws Exception {
    InvocationContext context = new InvocationContext();
    context.put(InvocationContext.EVENT, Event.NODE_ADDED);
    context.put(InvocationContext.CURRENT_ITEM, file(filePath));
    return context;
  }

  private InvocationContext propertyAdded(String filePath) throws Exception {
    NodeImpl file = file(filePath);
    PropertyImpl property = mock(PropertyImpl.class);
    when(property.getName()).thenReturn("exo:recycleBinOwner");
    when(property.getParent()).thenReturn(file);
    InvocationContext context = new InvocationContext();
    context.put(InvocationContext.EVENT, Event.PROPERTY_ADDED);
    context.put(InvocationContext.CURRENT_ITEM, property);
    return context;
  }

  private NodeImpl file(String path) throws Exception {
    NodeImpl file = mock(NodeImpl.class);
    when(file.getPath()).thenReturn(path);
    when(file.isNodeType(NodetypeConstant.NT_RESOURCE)).thenReturn(false);
    when(file.isNodeType(NodetypeConstant.NT_FILE)).thenReturn(true);
    when(file.getInternalIdentifier()).thenReturn("file-id");
    return file;
  }

}
