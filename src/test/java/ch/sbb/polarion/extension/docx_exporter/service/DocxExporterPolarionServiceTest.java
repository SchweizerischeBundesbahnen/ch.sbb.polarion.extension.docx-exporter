package ch.sbb.polarion.extension.docx_exporter.service;

import ch.sbb.polarion.extension.docx_exporter.rest.model.attachments.TestRunAttachment;
import ch.sbb.polarion.extension.generic.service.PolarionCollectionExecutor;
import ch.sbb.polarion.extension.generic.settings.NamedSettingsRegistry;
import ch.sbb.polarion.extension.generic.settings.SettingId;
import ch.sbb.polarion.extension.generic.settings.SettingName;
import ch.sbb.polarion.extension.generic.util.ScopeUtils;
import ch.sbb.polarion.extension.docx_exporter.rest.model.collections.DocumentCollectionEntry;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.authorization.AuthorizationModel;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.stylepackage.DocIdentifier;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.stylepackage.StylePackageModel;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.stylepackage.StylePackageWeightInfo;
import ch.sbb.polarion.extension.docx_exporter.settings.AuthorizationSettings;
import ch.sbb.polarion.extension.docx_exporter.settings.StylePackageSettings;
import com.polarion.alm.projects.IProjectService;
import com.polarion.alm.shared.api.model.baselinecollection.BaselineCollection;
import com.polarion.alm.shared.api.model.baselinecollection.BaselineCollectionReference;
import com.polarion.alm.shared.api.model.document.DocumentReference;
import com.polarion.alm.shared.api.model.space.SpaceReference;
import com.polarion.alm.shared.api.transaction.ReadOnlyTransaction;
import com.polarion.alm.shared.api.transaction.RunnableInReadOnlyTransaction;
import com.polarion.alm.shared.api.transaction.TransactionalExecutor;
import com.polarion.alm.tracker.ITestManagementService;
import com.polarion.alm.tracker.ITrackerService;
import com.polarion.alm.tracker.model.IModule;
import com.polarion.alm.tracker.model.ITestRecord;
import com.polarion.alm.tracker.model.ITestRun;
import com.polarion.alm.tracker.model.ITestRunAttachment;
import com.polarion.alm.tracker.model.ITestStepResult;
import com.polarion.alm.tracker.model.ITrackerProject;
import com.polarion.alm.tracker.model.IWorkItem;
import com.polarion.alm.tracker.model.baselinecollection.IBaselineCollection;
import com.polarion.alm.tracker.model.baselinecollection.IBaselineCollectionElement;
import com.polarion.platform.IPlatformService;
import com.polarion.platform.persistence.IDataService;
import com.polarion.platform.persistence.spi.PObjectList;
import com.polarion.platform.security.ISecurityService;
import com.polarion.platform.service.repository.IRepositoryService;
import com.polarion.subterra.base.data.identification.IContextId;
import com.polarion.subterra.base.location.ILocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unused")
class DocxExporterPolarionServiceTest {

    private final ITrackerService trackerService = mock(ITrackerService.class);
    private final ITestManagementService testManagementService = mock(ITestManagementService.class);
    private StylePackageSettings stylePackageSettings;
    private final DocxExporterPolarionService service = new DocxExporterPolarionService(
            trackerService,
            mock(IProjectService.class),
            mock(ISecurityService.class),
            mock(IPlatformService.class),
            mock(IRepositoryService.class),
            testManagementService
    );

    @BeforeEach
    void setUp() {
        stylePackageSettings = mock(StylePackageSettings.class);
        when(stylePackageSettings.getFeatureName()).thenReturn("style-package");
        NamedSettingsRegistry.INSTANCE.clear();
        NamedSettingsRegistry.INSTANCE.register(List.of(stylePackageSettings));
    }

    @Test
    void testGetProjectFromScope_ValidScope() {
        String scope = "project/validProjectId/";
        String expectedProjectId = "validProjectId";
        ITrackerProject mockProject = mock(ITrackerProject.class);

        DocxExporterPolarionService polarionService = mock(DocxExporterPolarionService.class);
        when(polarionService.getProjectFromScope(anyString())).thenCallRealMethod();
        when(polarionService.getTrackerProject(anyString())).thenReturn(mockProject);

        try (MockedStatic<ScopeUtils> mockScopeUtils = mockStatic(ScopeUtils.class)) {
            mockScopeUtils.when(() -> ScopeUtils.getProjectFromScope(anyString())).thenReturn(expectedProjectId);

            ITrackerProject result = polarionService.getProjectFromScope(scope);

            assertNotNull(result);
            verify(polarionService, times(1)).getTrackerProject(expectedProjectId);
        }
    }

    @Test
    void testGetProjectFromScope_InvalidScope() {
        try (MockedStatic<ScopeUtils> mockScopeUtils = mockStatic(ScopeUtils.class)) {
            mockScopeUtils.when(() -> ScopeUtils.getProjectFromScope(anyString())).thenReturn(null);

            IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> service.getProjectFromScope("invalidScope"));

            assertEquals("Wrong scope format: invalidScope. Should be of form 'project/{projectId}/'", exception.getMessage());
        }
    }

    @Test
    void testGetStylePackagesWeights() {
        String scope = "project/someProjectId";
        Collection<SettingName> settingNames = List.of(
                SettingName.builder().id("id1").name("name1").scope(scope).build(),
                SettingName.builder().id("id2").name("name2").scope(scope).build()
        );
        StylePackageModel mockModel1 = mock(StylePackageModel.class);
        StylePackageModel mockModel2 = mock(StylePackageModel.class);

        when(stylePackageSettings.readNames(scope)).thenReturn(settingNames);
        when(stylePackageSettings.read(eq(scope), any(SettingId.class), isNull()))
                .thenReturn(mockModel1)
                .thenReturn(mockModel2);
        when(mockModel1.getWeight()).thenReturn(1.0f);
        when(mockModel2.getWeight()).thenReturn(2.0f);

        Collection<StylePackageWeightInfo> result = service.getStylePackagesWeights(scope);

        assertNotNull(result);
        assertEquals(2, result.size());
        verify(stylePackageSettings, times(2)).read(anyString(), any(SettingId.class), isNull());
    }

    @Test
    void testUpdateStylePackagesWeights() {
        List<StylePackageWeightInfo> weightInfos = new ArrayList<>();
        weightInfos.add(new StylePackageWeightInfo("Package1", "project/someProjectId", 1.0f));
        weightInfos.add(new StylePackageWeightInfo("Package2", "project/someProjectId", 2.0f));

        StylePackageModel mockModel = mock(StylePackageModel.class);

        when(stylePackageSettings.read(anyString(), any(SettingId.class), isNull())).thenReturn(mockModel);

        service.updateStylePackagesWeights(weightInfos);

        verify(stylePackageSettings, times(2)).read(anyString(), any(SettingId.class), isNull());
        verify(stylePackageSettings, times(2)).save(anyString(), any(SettingId.class), any(StylePackageModel.class));
    }

    @Test
    void testGetSuitableStylePackages() {
        Collection<SettingName> result = service.getSuitableStylePackages(List.of());
        assertNotNull(result);
        assertTrue(result.isEmpty());

        String projectId = "someProjectId";
        String spaceId = "someSpaceId";
        String documentName = "documentName";
        Collection<SettingName> defaultSettingNames = List.of(
                SettingName.builder().id("d1").name("default1").scope("").build(),
                SettingName.builder().id("d2").name("default2").scope("").build()
        );
        StylePackageModel defaultMockModel1 = mock(StylePackageModel.class);
        when(defaultMockModel1.getWeight()).thenReturn(10f);
        StylePackageModel defaultMockModel2 = mock(StylePackageModel.class);
        when(defaultMockModel2.getWeight()).thenReturn(16f);
        Collection<SettingName> settingNames = List.of(
                SettingName.builder().id("id1").name("name1").scope("project/someProjectId/").build(),
                SettingName.builder().id("id4").name("name4").scope("project/someProjectId/").build(),
                SettingName.builder().id("id2").name("name2").scope("project/someProjectId/").build(),
                SettingName.builder().id("id5").name("name5").scope("project/someProjectId/").build(),
                SettingName.builder().id("id3").name("name3").scope("project/someProjectId/").build()
        );
        StylePackageModel mockModel1 = mock(StylePackageModel.class);
        when(mockModel1.getWeight()).thenReturn(0.5f);
        StylePackageModel mockModel2 = mock(StylePackageModel.class);
        when(mockModel2.getWeight()).thenReturn(50.1f);
        StylePackageModel mockModel3 = mock(StylePackageModel.class);
        when(mockModel3.getWeight()).thenReturn(50.0f);
        StylePackageModel mockModel4 = mock(StylePackageModel.class);
        when(mockModel4.getWeight()).thenReturn(50.0f);
        StylePackageModel mockModel5 = mock(StylePackageModel.class);
        when(mockModel5.getWeight()).thenReturn(50.0f);

        when(stylePackageSettings.readNames("")).thenReturn(defaultSettingNames);
        when(stylePackageSettings.readNames(ScopeUtils.getScopeFromProject(projectId))).thenReturn(settingNames);
        when(stylePackageSettings.read(eq(""), eq(SettingId.fromName("default1")), isNull())).thenReturn(defaultMockModel1);
        when(stylePackageSettings.read(eq(""), eq(SettingId.fromName("default2")), isNull())).thenReturn(defaultMockModel2);
        when(stylePackageSettings.read(eq("project/someProjectId/"), eq(SettingId.fromName("name1")), isNull())).thenReturn(mockModel1);
        when(stylePackageSettings.read(eq("project/someProjectId/"), eq(SettingId.fromName("name2")), isNull())).thenReturn(mockModel2);
        when(stylePackageSettings.read(eq("project/someProjectId/"), eq(SettingId.fromName("name3")), isNull())).thenReturn(mockModel3);
        when(stylePackageSettings.read(eq("project/someProjectId/"), eq(SettingId.fromName("name4")), isNull())).thenReturn(mockModel4);
        when(stylePackageSettings.read(eq("project/someProjectId/"), eq(SettingId.fromName("name5")), isNull())).thenReturn(mockModel5);

        result = service.getSuitableStylePackages(List.of(new DocIdentifier(projectId, spaceId, documentName)));

        assertNotNull(result);
        assertEquals(5, result.size());
        assertEquals(List.of("name2", "name3", "name4", "name5", "name1"), result.stream().map(SettingName::getName).toList());

        result = service.getSuitableStylePackages(List.of(new DocIdentifier(projectId, spaceId, documentName), new DocIdentifier("anotherProject", spaceId, documentName)));
        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(List.of("default2", "default1"), result.stream().map(SettingName::getName).toList());
    }

    @Test
    void testStylePackageSuitabilityAtRevision() {
        String projectId = stubStatusQueryMatchingOnlyAtRevision100();

        Collection<SettingName> atRevision = service.getSuitableStylePackages(List.of(DocIdentifier.builder().projectId(projectId).spaceId("space").documentName("Doc1").revision("100").build()));
        assertEquals(List.of("byStatus", "generic"), atRevision.stream().map(SettingName::getName).toList());

        Collection<SettingName> atHead = service.getSuitableStylePackages(List.of(new DocIdentifier(projectId, "space", "Doc1")));
        assertEquals(List.of("generic"), atHead.stream().map(SettingName::getName).toList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testStylePackageSuitabilityAtTheRevisionTheCollectionHoldsTheDocumentAt() {
        String projectId = stubStatusQueryMatchingOnlyAtRevision100();
        DocIdentifier fromCollection = DocIdentifier.builder().projectId(projectId).spaceId("space").documentName("Doc1").collection("3").build();

        try (MockedStatic<TransactionalExecutor> transactionalExecutor = mockStatic(TransactionalExecutor.class);
             MockedStatic<PolarionCollectionExecutor> collectionExecutor = mockStatic(PolarionCollectionExecutor.class)) {
            transactionalExecutor.when(() -> TransactionalExecutor.executeSafelyInReadOnlyTransaction(any()))
                    .thenAnswer(invocation -> ((RunnableInReadOnlyTransaction<Object>) invocation.getArgument(0)).run(mock(ReadOnlyTransaction.class)));
            collectionExecutor.when(() -> PolarionCollectionExecutor.resolveDocument(eq(projectId), eq("3"), any(DocumentReference.class), any(ReadOnlyTransaction.class)))
                    .thenReturn(new DocumentReference(new SpaceReference(projectId, "space"), "Doc1", "100", null));

            Collection<SettingName> suitable = service.getSuitableStylePackages(List.of(fromCollection));
            assertEquals(List.of("byStatus", "generic"), suitable.stream().map(SettingName::getName).toList());
        }
    }

    @Test
    void testCollectionIsNotResolvedForAnItemWhichIsNoDocument() {
        String projectId = stubStatusQueryMatchingOnlyAtRevision100();
        List<DocIdentifier> notDocuments = List.of(
                DocIdentifier.builder().projectId("").spaceId("space").documentName("Doc1").collection("3").build(),
                DocIdentifier.builder().projectId(projectId).spaceId("").documentName("Doc1").collection("3").build(),
                DocIdentifier.builder().projectId(projectId).spaceId("space").documentName("").collection("3").build()
        );

        try (MockedStatic<TransactionalExecutor> transactionalExecutor = mockStatic(TransactionalExecutor.class)) {
            notDocuments.forEach(docIdentifier -> service.getSuitableStylePackages(List.of(docIdentifier)));

            transactionalExecutor.verifyNoInteractions();
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private String stubStatusQueryMatchingOnlyAtRevision100() {
        IDataService dataService = mock(IDataService.class);
        when(trackerService.getDataService()).thenReturn(dataService);

        IModule module = mock(IModule.class);
        when(module.getProjectId()).thenReturn("someProjectId");
        ILocation location = mock(ILocation.class);
        when(module.getModuleLocation()).thenReturn(location);
        when(location.getLocationPath()).thenReturn("space/Doc1");
        when(dataService.searchInstances(IModule.PROTO, "status_query", "name")).thenReturn(new PObjectList(dataService, List.of()));
        when(dataService.searchInstancesInBaseline(IModule.PROTO, "status_query", "name", "100")).thenReturn(new PObjectList(dataService, List.of(module)));

        String projectId = "someProjectId";
        Collection<SettingName> settingNames = List.of(
                SettingName.builder().id("id1").name("byStatus").scope("project/someProjectId/").build(),
                SettingName.builder().id("id2").name("generic").scope("project/someProjectId/").build()
        );
        when(stylePackageSettings.readNames(ScopeUtils.getScopeFromProject(projectId))).thenReturn(settingNames);
        when(stylePackageSettings.read(eq("project/someProjectId/"), eq(SettingId.fromName("byStatus")), isNull()))
                .thenReturn(StylePackageModel.builder().weight(10f).matchingQuery("status_query").build());
        when(stylePackageSettings.read(eq("project/someProjectId/"), eq(SettingId.fromName("generic")), isNull()))
                .thenReturn(StylePackageModel.builder().weight(5f).build());
        return projectId;
    }

    @Test
    void testGetDocumentsFromCollection() {
        String projectId = "testProjectId";
        String collectionId = "testCollectionId";

        IBaselineCollection mockCollection = mock(IBaselineCollection.class);
        BaselineCollectionReference mockBaselineCollectionReference = mock(BaselineCollectionReference.class);

        IModule mockModule1 = mock(IModule.class);
        IModule mockModule2 = mock(IModule.class);

        when(mockModule1.getProjectId()).thenReturn(projectId);
        when(mockModule1.getModuleFolder()).thenReturn("space 1");
        when(mockModule1.getModuleName()).thenReturn("test Module1");
        when(mockModule1.getRevision()).thenReturn("1");

        when(mockModule2.getProjectId()).thenReturn(projectId);
        when(mockModule2.getModuleFolder()).thenReturn("_default");
        when(mockModule2.getModuleName()).thenReturn("test Module2");
        when(mockModule2.getRevision()).thenReturn("2");

        IBaselineCollectionElement mockElement1 = mock(IBaselineCollectionElement.class);
        IBaselineCollectionElement mockElement2 = mock(IBaselineCollectionElement.class);

        when(mockElement1.getObjectWithRevision()).thenReturn(mockModule1);
        when(mockElement2.getObjectWithRevision()).thenReturn(mockModule2);

        BaselineCollection baselineCollection = mock(BaselineCollection.class);
        when(mockCollection.getElements()).thenReturn(List.of(mockElement1, mockElement2));
        when(mockBaselineCollectionReference.get(Mockito.any())).thenReturn(baselineCollection);
        when(baselineCollection.getOldApi()).thenReturn(mockCollection);

        try (MockedConstruction<BaselineCollectionReference> mockedStaticReference = mockConstruction(BaselineCollectionReference.class, (mock, context) -> {
            when(mock.get(Mockito.any())).thenReturn(baselineCollection);
            when(mock.getWithRevision(Mockito.anyString())).thenReturn(mock);
        })) {
            List<DocumentCollectionEntry> result = service.getDocumentsFromCollection(projectId, collectionId, null, mock(ReadOnlyTransaction.class));

            assertNotNull(result);
            assertEquals(2, result.size());
            assertEquals("space 1", result.get(0).getSpaceId());
            assertEquals("test Module1", result.get(0).getDocumentName());
            assertEquals("1", result.get(0).getRevision());

            assertEquals("_default", result.get(1).getSpaceId());
            assertEquals("test Module2", result.get(1).getDocumentName());
            assertEquals("2", result.get(1).getRevision());

            List<DocumentCollectionEntry> resultWithRevision = service.getDocumentsFromCollection(projectId, collectionId, "1234", mock(ReadOnlyTransaction.class));

            assertNotNull(resultWithRevision);
            assertEquals(2, resultWithRevision.size());
            assertEquals("space 1", resultWithRevision.get(0).getSpaceId());
            assertEquals("test Module1", resultWithRevision.get(0).getDocumentName());
            assertEquals("1", resultWithRevision.get(0).getRevision());

            assertEquals("_default", resultWithRevision.get(1).getSpaceId());
            assertEquals("test Module2", resultWithRevision.get(1).getDocumentName());
            assertEquals("2", resultWithRevision.get(1).getRevision());

        }
    }

    @Test
    void testGetTestRun() {
        ITestRun headTestRun = mock(ITestRun.class);
        ITestRun revisionTestRun = mock(ITestRun.class);
        when(testManagementService.getTestRun("testProjectId", "testTestRunId", null)).thenReturn(headTestRun);
        when(testManagementService.getTestRun("testProjectId", "testTestRunId", "1234")).thenReturn(revisionTestRun);

        ITestRun testRun = service.getTestRun("testProjectId", "testTestRunId", null);
        assertNotNull(testRun);
        ITestRun testRunWithRevision = service.getTestRun("testProjectId", "testTestRunId", "1234");
        assertNotNull(testRunWithRevision);

        ITestRun nonExistingTestRun = mock(ITestRun.class);
        when(nonExistingTestRun.isUnresolvable()).thenReturn(true);
        when(testManagementService.getTestRun("testProjectId", "nonExistingTestRun", null)).thenReturn(nonExistingTestRun);
        assertThrows(IllegalArgumentException.class, () -> service.getTestRun("testProjectId", "nonExistingTestRun", null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void testGetTestRunAttachments() {

        ITestRunAttachment rootAttachment = mock(ITestRunAttachment.class); // an attachment on the test run itself
        when(rootAttachment.getFileName()).thenReturn("rootAttachment.txt");

        ITestRecord record1 = mock(ITestRecord.class);
        ITestRunAttachment record1Attachment = mock(ITestRunAttachment.class);
        when(record1Attachment.getFileName()).thenReturn("record1.pdf");
        when(record1.getAttachments()).thenReturn(List.of(record1Attachment));

        ITestRecord record2 = mock(ITestRecord.class);
        ITestRunAttachment record2Attachment = mock(ITestRunAttachment.class);
        when(record2Attachment.getFileName()).thenReturn("record2.txt");
        when(record2.getAttachments()).thenReturn(List.of(record2Attachment));

        ITestRecord record3 = mock(ITestRecord.class);

        ITestRunAttachment record2step1Attachment1 = mock(ITestRunAttachment.class);
        when(record2step1Attachment1.getFileName()).thenReturn("record2step1Attachment1.txt");
        ITestRunAttachment record2step1Attachment2 = mock(ITestRunAttachment.class);
        when(record2step1Attachment2.getFileName()).thenReturn("record2step1Attachment2.txt");
        ITestRunAttachment record2step2Attachment1 = mock(ITestRunAttachment.class);
        when(record2step2Attachment1.getFileName()).thenReturn("record2step2Attachment1.txt");

        ITestStepResult record2step1 = mock(ITestStepResult.class);
        when(record2step1.getAttachments()).thenReturn(List.of(record2step1Attachment1, record2step1Attachment2));
        ITestStepResult record2step2 = mock(ITestStepResult.class);
        when(record2step2.getAttachments()).thenReturn(List.of(record2step2Attachment1));
        when(record2.getTestStepResults()).thenReturn(List.of(record2step1, record2step2));

        ITestRun testRun = mock(ITestRun.class);
        when(testRun.isUnresolvable()).thenReturn(false);
        when(testRun.getAllRecords()).thenReturn(List.of(record1, record2, record3));
        when(testRun.getAttachments()).thenReturn(new PObjectList(null,
                List.of(rootAttachment, record1Attachment, record2Attachment, record2step1Attachment1, record2step1Attachment2, record2step2Attachment1)));
        when(testManagementService.getTestRun("testProjectId", "testTestRunId", null)).thenReturn(testRun);

        List<TestRunAttachment> testRunAttachments = service.getTestRunAttachments("testProjectId", "testTestRunId", null, null, null);
        assertNotNull(testRunAttachments);
        assertEquals(6, testRunAttachments.size());

        List<TestRunAttachment> testRunAttachmentsFilteredPdf = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.pdf", null);
        assertNotNull(testRunAttachmentsFilteredPdf);
        assertEquals(1, testRunAttachmentsFilteredPdf.size());

        List<TestRunAttachment> testRunAttachmentsFilteredTxt = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.txt", null);
        assertNotNull(testRunAttachmentsFilteredTxt);
        assertEquals(5, testRunAttachmentsFilteredTxt.size());

        List<TestRunAttachment> testRunAttachmentsFilteredAll = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", null);
        assertNotNull(testRunAttachmentsFilteredAll);
        assertEquals(6, testRunAttachmentsFilteredAll.size());

        List<TestRunAttachment> testRunAttachmentsFilteredNone = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.png", null);
        assertNotNull(testRunAttachmentsFilteredNone);
        assertEquals(0, testRunAttachmentsFilteredNone.size());

        IWorkItem workItem1 = mock(IWorkItem.class);
        IWorkItem workItem2 = mock(IWorkItem.class);
        when(record1.getTestCase()).thenReturn(workItem1);
        when(record2.getTestCase()).thenReturn(workItem2);

        when(testRun.getValue("someBooleanField")).thenReturn(true);
        when(workItem1.getValue("someBooleanField")).thenReturn(null);
        when(workItem2.getValue("someBooleanField")).thenReturn(null);
        List<TestRunAttachment> result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertEquals(6, result.size());

        List<TestRunAttachment> testRunAttachmentsFilteredWithNullValue = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertNotNull(testRunAttachmentsFilteredWithNullValue);
        assertEquals(6, testRunAttachmentsFilteredWithNullValue.size());

        when(workItem1.getValue("someBooleanField")).thenReturn("true");
        List<TestRunAttachment> testRunAttachmentsFilteredWithWrongTypeValue = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertNotNull(testRunAttachmentsFilteredWithWrongTypeValue);
        assertEquals(5, testRunAttachmentsFilteredWithWrongTypeValue.size());

        when(workItem1.getValue("someBooleanField")).thenReturn(false);
        List<TestRunAttachment> testRunAttachmentsFilteredWithFalseValue = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertNotNull(testRunAttachmentsFilteredWithFalseValue);
        assertEquals(5, testRunAttachmentsFilteredWithFalseValue.size());

        when(workItem1.getValue("someBooleanField")).thenReturn(true);
        when(workItem2.getValue("someBooleanField")).thenReturn(false);
        result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertEquals(2, result.size());

        when(testRun.getValue("someBooleanField")).thenReturn(false);
        when(workItem1.getValue("someBooleanField")).thenReturn(true);
        when(workItem2.getValue("someBooleanField")).thenReturn(true);
        result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertEquals(6, result.size());

        when(workItem1.getValue("someBooleanField")).thenReturn(false);
        when(workItem2.getValue("someBooleanField")).thenReturn(false);
        result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertEquals(1, result.size());

        when(testRun.getValue("someBooleanField")).thenReturn(true);
        when(workItem1.getValue("someBooleanField")).thenReturn(null);
        when(workItem2.getValue("someBooleanField")).thenReturn(false);
        result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertEquals(2, result.size());

        when(testRun.getValue("someBooleanField")).thenReturn(null);
        when(workItem1.getValue("someBooleanField")).thenReturn(false);
        when(workItem2.getValue("someBooleanField")).thenReturn(null);
        result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertEquals(1, result.size());

        when(testRun.getValue("someBooleanField")).thenReturn(false);
        when(workItem1.getValue("someBooleanField")).thenReturn("notBoolean");
        when(workItem2.getValue("someBooleanField")).thenReturn(null);
        result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", "someBooleanField");
        assertEquals(1, result.size());

        when(workItem1.getValue("someBooleanField")).thenReturn(true);
        when(workItem2.getValue("someBooleanField")).thenReturn(true);
        result = service.getTestRunAttachments("testProjectId", "testTestRunId", null, "*.*", null);
        assertEquals(6, result.size());
    }

    @Test
    void testGetTestRunAttachment() {
        ITestRun testRun = mock(ITestRun.class);
        when(testRun.isUnresolvable()).thenReturn(false);
        ITestRunAttachment attachment = mock(ITestRunAttachment.class);
        when(testRun.getAttachment("testAttachmentId")).thenReturn(attachment);
        when(testManagementService.getTestRun("testProjectId", "testTestRunId", null)).thenReturn(testRun);
        when(testManagementService.getTestRun("testProjectId", "testTestRunId", "1234")).thenReturn(testRun);

        ITestRunAttachment testRunAttachment = service.getTestRunAttachment("testProjectId", "testTestRunId", "testAttachmentId", null);
        assertNotNull(testRunAttachment);
        ITestRunAttachment testRunAttachmentWithRevision = service.getTestRunAttachment("testProjectId", "testTestRunId", "testAttachmentId", "1234");
        assertNotNull(testRunAttachmentWithRevision);

        assertThrows(IllegalArgumentException.class, () -> service.getTestRunAttachment("testProjectId", "testTestRunId", "nonExistingAttachmentId", null));
    }

    @Test
    void userAuthorizedForExportWhenUnrestricted() {
        // No roles configured => export available to everyone, no role lookup needed
        registerAuthorizationModel(new AuthorizationModel(List.of(), List.of()));
        assertTrue(service.userAuthorizedForExport("proj"));
    }

    @Test
    void userAuthorizedForExportWhenUserHasAllowedGlobalRole() {
        ISecurityService securityService = mock(ISecurityService.class);
        DocxExporterPolarionService svc = authorizationService(securityService);
        registerAuthorizationModel(new AuthorizationModel(List.of("admin"), List.of()));

        when(securityService.getCurrentUser()).thenReturn("user1");
        when(securityService.getRolesForUser("user1")).thenReturn(List.of("developer", "admin"));

        assertTrue(svc.userAuthorizedForExport("proj"));
    }

    @Test
    void userAuthorizedForExportWhenUserHasAllowedProjectRole() {
        ISecurityService securityService = mock(ISecurityService.class);
        DocxExporterPolarionService svc = authorizationService(securityService);
        registerAuthorizationModel(new AuthorizationModel(List.of("globalOnly"), List.of("reviewer")));

        ITrackerProject trackerProject = mock(ITrackerProject.class);
        IContextId contextId = mock(IContextId.class);
        when(trackerProject.getContextId()).thenReturn(contextId);
        doReturn(trackerProject).when(svc).getTrackerProject("proj");

        when(securityService.getCurrentUser()).thenReturn("user1");
        when(securityService.getRolesForUser("user1")).thenReturn(List.of("developer"));
        when(securityService.getRolesForUser("user1", contextId)).thenReturn(List.of("reviewer"));

        assertTrue(svc.userAuthorizedForExport("proj"));
    }

    @Test
    void userNotAuthorizedForExportWhenNoRoleMatches() {
        ISecurityService securityService = mock(ISecurityService.class);
        DocxExporterPolarionService svc = authorizationService(securityService);
        registerAuthorizationModel(new AuthorizationModel(List.of("admin"), List.of("reviewer")));

        ITrackerProject trackerProject = mock(ITrackerProject.class);
        IContextId contextId = mock(IContextId.class);
        when(trackerProject.getContextId()).thenReturn(contextId);
        doReturn(trackerProject).when(svc).getTrackerProject("proj");

        when(securityService.getCurrentUser()).thenReturn("user1");
        when(securityService.getRolesForUser("user1")).thenReturn(List.of("developer"));
        when(securityService.getRolesForUser("user1", contextId)).thenReturn(List.of("developer"));

        assertFalse(svc.userAuthorizedForExport("proj"));
    }

    @Test
    void userNotAuthorizedForExportWhenProjectIdNullAndNoGlobalRole() {
        ISecurityService securityService = mock(ISecurityService.class);
        DocxExporterPolarionService svc = authorizationService(securityService);
        registerAuthorizationModel(new AuthorizationModel(List.of("admin"), List.of()));

        when(securityService.getCurrentUser()).thenReturn("user1");
        when(securityService.getRolesForUser("user1")).thenReturn(List.of("developer"));

        // No project → only global roles apply; none match → denied (no project-context lookup).
        assertFalse(svc.userAuthorizedForExport(null));
    }

    private DocxExporterPolarionService authorizationService(ISecurityService securityService) {
        return spy(new DocxExporterPolarionService(
                trackerService,
                mock(IProjectService.class),
                securityService,
                mock(IPlatformService.class),
                mock(IRepositoryService.class),
                testManagementService
        ));
    }

    private void registerAuthorizationModel(AuthorizationModel model) {
        AuthorizationSettings authorizationSettings = mock(AuthorizationSettings.class);
        when(authorizationSettings.getFeatureName()).thenReturn(AuthorizationSettings.FEATURE_NAME);
        when(authorizationSettings.read(nullable(String.class), any(SettingId.class), isNull())).thenReturn(model);
        NamedSettingsRegistry.INSTANCE.register(List.of(authorizationSettings));
    }

}
