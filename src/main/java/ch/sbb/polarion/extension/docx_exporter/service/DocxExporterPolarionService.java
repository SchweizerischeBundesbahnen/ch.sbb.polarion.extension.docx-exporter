package ch.sbb.polarion.extension.docx_exporter.service;

import ch.sbb.polarion.extension.generic.service.PolarionCollectionExecutor;
import ch.sbb.polarion.extension.generic.service.PolarionService;
import ch.sbb.polarion.extension.generic.settings.GenericNamedSettings;
import ch.sbb.polarion.extension.generic.settings.NamedSettings;
import ch.sbb.polarion.extension.generic.settings.NamedSettingsRegistry;
import ch.sbb.polarion.extension.generic.settings.SettingId;
import ch.sbb.polarion.extension.generic.settings.SettingName;
import ch.sbb.polarion.extension.generic.util.ScopeUtils;
import ch.sbb.polarion.extension.docx_exporter.rest.model.attachments.TestRunAttachment;
import ch.sbb.polarion.extension.docx_exporter.rest.model.collections.DocumentCollectionEntry;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.authorization.AuthorizationModel;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.stylepackage.DocIdentifier;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.stylepackage.StylePackageModel;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.stylepackage.StylePackageWeightInfo;
import ch.sbb.polarion.extension.docx_exporter.settings.AuthorizationSettings;
import ch.sbb.polarion.extension.docx_exporter.settings.StylePackageSettings;
import ch.sbb.polarion.extension.docx_exporter.util.WildcardUtils;
import com.polarion.alm.projects.IProjectService;
import com.polarion.alm.shared.api.model.baselinecollection.BaselineCollection;
import com.polarion.alm.shared.api.model.baselinecollection.BaselineCollectionReference;
import com.polarion.alm.shared.api.model.document.DocumentReference;
import com.polarion.alm.shared.api.model.space.SpaceReference;
import com.polarion.alm.shared.api.transaction.ReadOnlyTransaction;
import com.polarion.alm.shared.api.transaction.TransactionalExecutor;
import com.polarion.alm.tracker.ITestManagementService;
import com.polarion.alm.tracker.ITrackerService;
import com.polarion.alm.tracker.model.IModule;
import com.polarion.alm.tracker.model.ITestRun;
import com.polarion.alm.tracker.model.ITestRunAttachment;
import com.polarion.alm.tracker.model.ITrackerProject;
import com.polarion.alm.tracker.model.baselinecollection.IBaselineCollection;
import com.polarion.alm.tracker.model.baselinecollection.IBaselineCollectionElement;
import com.polarion.core.util.StringUtils;
import com.polarion.platform.IPlatformService;
import com.polarion.platform.persistence.IDataService;
import com.polarion.platform.persistence.model.IPObjectList;
import com.polarion.platform.security.ISecurityService;
import com.polarion.platform.service.repository.IRepositoryService;
import com.polarion.subterra.base.data.identification.IContextId;
import com.polarion.portal.internal.server.navigation.TestManagementServiceAccessor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class DocxExporterPolarionService extends PolarionService {

    protected final ITestManagementService testManagementService;

    public DocxExporterPolarionService() {
        super();
        this.testManagementService = new TestManagementServiceAccessor().getTestingService();
    }

    public DocxExporterPolarionService(
            @NotNull ITrackerService trackerService,
            @NotNull IProjectService projectService,
            @NotNull ISecurityService securityService,
            @NotNull IPlatformService platformService,
            @NotNull IRepositoryService repositoryService,
            @NotNull ITestManagementService testManagementService
    ) {
        super(trackerService, projectService, securityService, platformService, repositoryService);
        this.testManagementService = testManagementService;
    }

    public @Nullable ITrackerProject getProjectFromScope(@Nullable String scope) {
        ITrackerProject project = null;

        if (scope != null && !scope.isEmpty()) {
            String projectId = ScopeUtils.getProjectFromScope(scope);
            if (projectId == null) {
                throw new IllegalArgumentException(String.format("Wrong scope format: %s. Should be of form 'project/{projectId}/'", scope));
            } else {
                project = getTrackerProject(projectId);
            }
        }
        return project;
    }

    public Collection<StylePackageWeightInfo> getStylePackagesWeights(@Nullable String scope) {
        StylePackageSettings stylePackageSettings = (StylePackageSettings) NamedSettingsRegistry.INSTANCE.getByFeatureName(StylePackageSettings.FEATURE_NAME);
        Collection<SettingName> stylePackageNames = stylePackageSettings.readNames(scope == null ? "" : scope);
        Collection<StylePackageWeightInfo> stylePackageWeightInfos = new ArrayList<>();
        for (SettingName settingName : stylePackageNames) {
            stylePackageWeightInfos.add(StylePackageWeightInfo.builder()
                    .name(settingName.getName())
                    .scope(settingName.getScope())
                    .weight(stylePackageSettings.read(settingName.getScope(), SettingId.fromName(settingName.getName()), null).getWeight())
                    .build());
        }
        return stylePackageWeightInfos;
    }

    public void updateStylePackagesWeights(@NotNull List<StylePackageWeightInfo> weightInfos) {
        StylePackageSettings stylePackageSettings = (StylePackageSettings) NamedSettingsRegistry.INSTANCE.getByFeatureName(StylePackageSettings.FEATURE_NAME);
        for (StylePackageWeightInfo weightInfo : weightInfos) {
            StylePackageModel model = stylePackageSettings.read(weightInfo.getScope(), SettingId.fromName(weightInfo.getName()), null);
            if (!Objects.equals(model.getWeight(), weightInfo.getWeight())) { // skip unnecessary updates
                model.setWeight(weightInfo.getWeight());
                stylePackageSettings.save(weightInfo.getScope(), SettingId.fromName(weightInfo.getName()), model);
            }
        }
    }

    public Collection<SettingName> getSuitableStylePackages(@NotNull List<DocIdentifier> docIdentifiers) {
        if (docIdentifiers.isEmpty()) {
            return new ArrayList<>();
        }
        StylePackageSettings stylePackageSettings = (StylePackageSettings) NamedSettingsRegistry.INSTANCE.getByFeatureName(StylePackageSettings.FEATURE_NAME);
        // if user mixes items from different projects then we can use only 'default'-level style packages
        String stylePackageScope = ScopeUtils.getScopeFromProject(docIdentifiers.stream().map(DocIdentifier::getProjectId).distinct().count() == 1 ? docIdentifiers.get(0).getProjectId() : GenericNamedSettings.DEFAULT_SCOPE);
        Collection<SettingName> stylePackageNames = stylePackageSettings.readNames(stylePackageScope);
        List<DocIdentifier> resolvedIdentifiers = docIdentifiers.stream().map(this::atCollectionRevision).toList();
        List<SettingName> names = stylePackageNames.stream().filter(stylePackageName -> resolvedIdentifiers.stream().allMatch(
                i -> isStylePackageSuitable(i, stylePackageSettings, stylePackageScope, stylePackageName))).toList();
        Map<SettingName, Float> weightsMap = new HashMap<>();
        names.forEach(name -> weightsMap.put(name, stylePackageSettings.read(name.getScope(), SettingId.fromName(name.getName()), null).getWeight()));
        return names.stream().sorted((o1, o2) -> {
            int compareResult = weightsMap.get(o2).compareTo(weightsMap.get(o1));
            return compareResult == 0 ? o1.getName().compareToIgnoreCase(o2.getName()) : compareResult;
        }).toList();
    }

    /**
     * A document opened from a collection has no revision of its own: the collection holds it at one, which the export
     * reads too, see {@code ModelObjectProvider.getDocument}.
     */
    private @NotNull DocIdentifier atCollectionRevision(@NotNull DocIdentifier docIdentifier) {
        String projectId = docIdentifier.getProjectId();
        String spaceId = docIdentifier.getSpaceId();
        if (docIdentifier.getRevision() != null || StringUtils.isEmpty(docIdentifier.getCollection())
                || StringUtils.isEmpty(projectId) || StringUtils.isEmpty(spaceId) || StringUtils.isEmpty(docIdentifier.getDocumentName())) {
            return docIdentifier;
        }
        DocumentReference document = new DocumentReference(new SpaceReference(projectId, spaceId), docIdentifier.getDocumentName());
        String revision = TransactionalExecutor.executeSafelyInReadOnlyTransaction(transaction ->
                PolarionCollectionExecutor.resolveDocument(projectId, docIdentifier.getCollection(), document, transaction).requestedRevision());
        return DocIdentifier.builder()
                .projectId(projectId)
                .spaceId(spaceId)
                .documentName(docIdentifier.getDocumentName())
                .revision(revision)
                .collection(docIdentifier.getCollection())
                .build();
    }

    @SuppressWarnings("unchecked")
    private boolean isStylePackageSuitable(@NotNull DocIdentifier docIdentifier,
                                           @NotNull StylePackageSettings stylePackageSettings, @NotNull String stylePackageScope, @NotNull SettingName stylePackageName) {
        StylePackageModel model = stylePackageSettings.read(stylePackageScope, SettingId.fromName(stylePackageName.getName()), null);

        if (StringUtils.isEmpty(model.getMatchingQuery())) {
            return true;
        } else {
            IDataService dataService = getTrackerService().getDataService();
            IPObjectList<IModule> suitableDocuments = docIdentifier.getRevision() != null
                    ? dataService.searchInstancesInBaseline(IModule.PROTO, model.getMatchingQuery(), "name", docIdentifier.getRevision())
                    : dataService.searchInstances(IModule.PROTO, model.getMatchingQuery(), "name");
            for (IModule suitableDocument : suitableDocuments) {
                if (sameDocument(docIdentifier.getProjectId(), docIdentifier.getSpaceId(), docIdentifier.getDocumentName(), suitableDocument)) {
                    return true;
                }
            }
            return false;
        }
    }

    private boolean sameDocument(@Nullable String projectId, @NotNull String spaceId, @NotNull String documentName, @NotNull IModule document) {
        if (projectId == null) {
            return document.getProjectId() == null && String.format("%s/%s", spaceId, documentName).equals(document.getModuleLocation().getLocationPath());
        } else {
            return projectId.equals(document.getProjectId()) && String.format("%s/%s", spaceId, documentName).equals(document.getModuleLocation().getLocationPath());
        }
    }

    public @NotNull ITestRun getTestRun(@NotNull String projectId, @NotNull String testRunId, @Nullable String revision) {
        ITestRun testRun = testManagementService.getTestRun(projectId, testRunId, revision);
        if (testRun.isUnresolvable()) {
            throw new IllegalArgumentException("Test run with id '%s' not found in project '%s'".formatted(testRunId, projectId));
        }
        return testRun;
    }

    public @NotNull List<TestRunAttachment> getTestRunAttachments(@NotNull String projectId, @NotNull String testRunId, @Nullable String revision, @Nullable String filter, @Nullable String testCaseFilterFieldId) {
        ITestRun testRun = getTestRun(projectId, testRunId, revision);

        boolean testRunFieldValue;
        if (testCaseFilterFieldId != null) {
            Object testRunFieldObj = testRun.getValue(testCaseFilterFieldId);
            testRunFieldValue = testRunFieldObj instanceof Boolean b && b;
        } else {
            testRunFieldValue = false;
        }

        List<ITestRunAttachment> attachments = new ArrayList<>(testRun.getAttachments()); // initially take all attachments
        if (!StringUtils.isEmpty(testCaseFilterFieldId)) {
            // filter out attachments from test records that do not match the test case filter
            testRun.getAllRecords().stream()
                    .filter(testRecord -> testRecord.getTestCase() != null)
                    .filter(testRecord -> {
                        Object value = testRecord.getTestCase().getValue(testCaseFilterFieldId);
                        boolean testCaseValue = value instanceof Boolean b && b;
                        return !Objects.equals(Boolean.TRUE, value != null ? testCaseValue : testRunFieldValue);
                    })
                    .forEach(testRecord -> {
                        // attachments on the test record itself (the last summary step)
                        attachments.removeAll(testRecord.getAttachments());
                        // attachments on the test steps
                        attachments.removeAll(testRecord.getTestStepResults().stream().flatMap(res -> res.getAttachments().stream()).toList());
                    });
        }
        return attachments.stream().filter(a -> filter == null || WildcardUtils.matches(a.getFileName(), filter))
                .map(TestRunAttachment::fromAttachment)
                .toList();
    }

    public @NotNull ITestRunAttachment getTestRunAttachment(@NotNull String projectId, @NotNull String testRunId, @NotNull String attachmentId, @Nullable String revision) {
        ITestRun testRun = getTestRun(projectId, testRunId, revision);
        ITestRunAttachment testRunAttachment = testRun.getAttachment(attachmentId);
        if (testRunAttachment == null) {
            throw new IllegalArgumentException("Attachment with id '%s' not found in test run '%s/%s'".formatted(attachmentId, projectId, testRunId));
        }
        return testRunAttachment;
    }

    public @NotNull List<DocumentCollectionEntry> getDocumentsFromCollection(@NotNull String projectId, @NotNull String collectionId, @Nullable String revision, @NotNull ReadOnlyTransaction transaction) {
        List<DocumentCollectionEntry> result = new ArrayList<>();

        BaselineCollectionReference baselineCollectionReference = new BaselineCollectionReference(projectId, collectionId);
        if (revision != null) {
            baselineCollectionReference = baselineCollectionReference.getWithRevision(revision);
        }

        BaselineCollection baselineCollection = baselineCollectionReference.get(transaction);
        IBaselineCollection collection = baselineCollection.getOldApi();

        List<IModule> modules = collection.getElements().stream()
                .map(IBaselineCollectionElement::getObjectWithRevision)
                .filter(IModule.class::isInstance)
                .map(IModule.class::cast)
                .toList();

        for (IModule module : modules) {
            DocumentCollectionEntry documentCollectionEntry = new DocumentCollectionEntry(
                    module.getProjectId(),
                    module.getModuleFolder(),
                    module.getModuleName(),
                    module.getRevision()
            );
            result.add(documentCollectionEntry);
        }

        return result;
    }

    /**
     * Checks whether the current user is allowed to export documents to DOCX for the given project.
     * <p>
     * Reads the {@link AuthorizationModel} configured for the project scope (with the usual global-scope
     * fallback of the settings framework). When no roles are configured the export is unrestricted and
     * everyone is allowed. Otherwise the user must hold at least one of the configured global roles, or —
     * when a project is given — one of the configured roles within that project's context.
     *
     * @param projectId project to export from, or {@code null} for a project-less export (only global roles apply)
     * @return {@code true} if the current user may export
     */
    public boolean userAuthorizedForExport(@Nullable String projectId) {
        AuthorizationModel authorizationModel = (AuthorizationModel)
                NamedSettingsRegistry.INSTANCE.getByFeatureName(AuthorizationSettings.FEATURE_NAME).read(
                        ScopeUtils.getScopeFromProject(projectId), SettingId.fromName(NamedSettings.DEFAULT_NAME), null);

        if (authorizationModel.isUnrestricted()) {
            return true;
        }

        List<String> allowedRoles = authorizationModel.getAllRoles();
        String currentUser = securityService.getCurrentUser();

        Collection<String> globalRoles = securityService.getRolesForUser(currentUser);
        if (globalRoles.stream().anyMatch(allowedRoles::contains)) {
            return true;
        }

        if (projectId != null) {
            IContextId projectContext = getTrackerProject(projectId).getContextId();
            Collection<String> projectRoles = securityService.getRolesForUser(currentUser, projectContext);
            return projectRoles.stream().anyMatch(allowedRoles::contains);
        }
        return false;
    }

}
