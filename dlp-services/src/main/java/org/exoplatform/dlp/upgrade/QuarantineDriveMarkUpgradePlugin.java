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
package org.exoplatform.dlp.upgrade;

import java.util.ArrayList;
import java.util.List;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.commons.upgrade.UpgradeProductPlugin;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.monitor.jvm.ServerStartupWaiter;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.dlp.connector.FileDlpConnector;
import org.exoplatform.dlp.constant.QuarantineMarkOutcome;
import org.exoplatform.services.cms.documents.security.RecycleBinDriveMark;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * Records, once, the drive each file already in quarantine was taken from,
 * read from its saved restore path, as the quarantine records it from now on
 * (481664): the release of such a file then takes the Recycle Bin's test, as
 * the release of a file quarantined since does. A file that already records
 * a drive is left as it is; a file whose drive cannot be recorded is logged
 * and left as it was, and the others go on. A run in which a file could not
 * be read or marked throws once the others are done, so that the upgrade
 * service records no execution: under the base gate the step is attempted
 * again each time the upgrade service starts (at a startup; in a cluster, on
 * the node that holds its election) until a run completes, the files already
 * marked being left as they are; a first run that failed at a version the server
 * already had waits for a newer version.
 * The step takes no lock: two servers starting together may both mark a file,
 * with the same drive, read from its restore path; should the engine refuse
 * the second save, that server's run throws while the file holds the other
 * server's mark. The execution record is the cluster's, so a run completed on
 * one server ends the attempts on every server. With no drive mark
 * registered, no file is marked and the run returns: the upgrade service
 * records it, and the step does not run again. It runs once the server has started, since
 * the drive mark is a Spring service of the documents add-on.
 */
public class QuarantineDriveMarkUpgradePlugin extends UpgradeProductPlugin {

  private static final Log    LOG                 = ExoLogger.getLogger(QuarantineDriveMarkUpgradePlugin.class);

  private static final String DESCRIPTION         = "Drive of the files already in quarantine";

  private static final String COLLABORATION_WS    = "collaboration";

  private static final String RESTORE_PATH        = "exo:restorePath";

  private static final String RECYCLE_BIN_OWNER   = "exo:recycleBinOwner";

  private static final String QUARANTINE_PATH     = "/" + FileDlpConnector.DLP_QUARANTINE_FOLDER;

  private final RepositoryService repositoryService;

  private final IndexingService   indexingService;

  public QuarantineDriveMarkUpgradePlugin(SettingService settingService,
                                          RepositoryService repositoryService,
                                          IndexingService indexingService,
                                          InitParams initParams) {
    super(settingService, initParams);
    this.repositoryService = repositoryService;
    this.indexingService = indexingService;
  }

  @Override
  public void processUpgrade(String oldVersion, String newVersion) {
    try {
      awaitServerStartup();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted before the server had started: the files in quarantine are not marked", e);
    }
    RecycleBinDriveMark driveMark = getDriveMark();
    if (driveMark == null) {
      LOG.info("{}: no drive mark registered, the files in quarantine are left as they are", DESCRIPTION);
      return;
    }
    int marked = markQuarantinedFiles(driveMark);
    LOG.info("{}: {} file(s) marked with the drive they were taken from", DESCRIPTION, marked);
  }

  /**
   * Marks each file in quarantine, then throws when one of them could not be
   * read or marked: the others are marked first.
   *
   * @return the number of files marked
   * @throws IllegalStateException when a file could not be read or marked
   */
  int markQuarantinedFiles(RecycleBinDriveMark driveMark) {
    int marked = 0;
    int failed = 0;
    for (String fileId : listQuarantinedFiles()) {
      QuarantineMarkOutcome outcome = mark(fileId, driveMark);
      if (outcome == QuarantineMarkOutcome.MARKED) {
        marked++;
      } else if (outcome == QuarantineMarkOutcome.FAILED) {
        failed++;
      }
    }
    if (failed > 0) {
      throw new IllegalStateException(DESCRIPTION + ": " + marked + " file(s) marked, " + failed
          + " could not be read or marked (named in the log): the step is attempted again each time the upgrade service"
          + " starts until a run completes; a first run that failed at a version the server already had waits for a newer version");
    }
    return marked;
  }

  private List<String> listQuarantinedFiles() {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    try {
      Session session = systemProvider.getSession(COLLABORATION_WS, repositoryService.getCurrentRepository());
      List<String> fileIds = new ArrayList<>();
      if (session.itemExists(QUARANTINE_PATH)) {
        NodeIterator files = ((Node) session.getItem(QUARANTINE_PATH)).getNodes();
        while (files.hasNext()) {
          fileIds.add(((ExtendedNode) files.nextNode()).getIdentifier());
        }
      }
      return fileIds;
    } catch (RepositoryException e) {
      throw new IllegalStateException("The files in quarantine could not be read: they are not marked", e);
    } finally {
      systemProvider.close();
    }
  }

  void awaitServerStartup() throws InterruptedException {
    ServerStartupWaiter.awaitServerStartup(PortalContainer.getInstance(), DESCRIPTION);
  }

  RecycleBinDriveMark getDriveMark() {
    return ExoContainerContext.getService(RecycleBinDriveMark.class);
  }

  /**
   * Reads the file again at its turn, in a session of its own: a file
   * released since the listing, or gone before that read, is left as it is;
   * one removed between that read and the save of its mark counts as failed.
   * A release that runs after this read and before the file's unindex still gets that unindex,
   * queued after the release's own index operations: the released file then
   * stays out of the file index until it next changes, the indexing batch
   * dropping the updates of an entity it deletes. When that release has moved
   * the file and taken its mark off before this step saves the mark, and
   * clears the restore path only after this read, the file keeps the mark
   * this step saved, in its folder.
   *
   * @return {@link QuarantineMarkOutcome#MARKED} when the file then records
   *         the drive it was taken from, {@link QuarantineMarkOutcome#FAILED}
   *         when it, or its drive, could not be read or written
   */
  private QuarantineMarkOutcome mark(String fileId, RecycleBinDriveMark driveMark) {
    SessionProvider systemProvider = SessionProvider.createSystemProvider();
    String path = null;
    try {
      Session session = systemProvider.getSession(COLLABORATION_WS, repositoryService.getCurrentRepository());
      Node file;
      try {
        file = ((ExtendedSession) session).getNodeByIdentifier(fileId);
        path = file.getPath();
        if (!FileDlpConnector.isUnderQuarantine(path) || !file.hasProperty(RESTORE_PATH) || file.hasProperty(RECYCLE_BIN_OWNER)) {
          return QuarantineMarkOutcome.LEFT;
        }
      } catch (ItemNotFoundException e) {
        return QuarantineMarkOutcome.LEFT;
      } catch (RepositoryException | RuntimeException e) {
        LOG.warn("{}: the quarantined file {} could not be read", DESCRIPTION, fileId, e);
        return QuarantineMarkOutcome.FAILED;
      }
      try {
        driveMark.mark(file, file.getProperty(RESTORE_PATH).getString());
        session.save();
        // A drive that is not resolved records nothing.
        return file.hasProperty(RECYCLE_BIN_OWNER) ? QuarantineMarkOutcome.MARKED : QuarantineMarkOutcome.LEFT;
      } catch (RepositoryException | RuntimeException e) {
        LOG.warn("{}: the drive the quarantined file {} was taken from could not be recorded", DESCRIPTION, path, e);
        try {
          session.refresh(false);
        } catch (RepositoryException refreshError) {
          LOG.warn("{}: the pending change of {} could not be discarded", DESCRIPTION, path, refreshError);
        }
        return QuarantineMarkOutcome.FAILED;
      } finally {
        // Written or not, the file stays out of the index, as the quarantine leaves it.
        unindex(fileId, path);
      }
    } catch (RepositoryException e) {
      LOG.warn("{}: the quarantined file {} could not be read", DESCRIPTION, fileId, e);
      return QuarantineMarkOutcome.FAILED;
    } finally {
      systemProvider.close();
    }
  }

  private void unindex(String fileId, String path) {
    try {
      indexingService.unindex(FileDlpConnector.TYPE, fileId);
    } catch (RuntimeException e) {
      LOG.warn("{}: the quarantined file {} could not be taken out of the index", DESCRIPTION, path, e);
    }
  }

}
