package org.guanzon.cas.inv.warehouse;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.logging.Level;
import java.util.logging.Logger;
import javafx.application.Platform;
import javax.script.ScriptException;
import javax.sql.rowset.CachedRowSet;
import net.sf.jasperreports.engine.JRException;
import org.apache.commons.codec.binary.Base64;
import org.guanzon.appdriver.agent.ActionAuthManager;
import org.guanzon.appdriver.agent.MatrixAuthChecker;
import org.guanzon.appdriver.agent.ShowDialogFX;
import org.guanzon.appdriver.agent.ShowMessageFX;
import org.guanzon.appdriver.agent.services.Model;
import org.guanzon.appdriver.agent.services.Transaction;
import org.guanzon.appdriver.agent.systables.Model_Transaction_Attachment;
import org.guanzon.appdriver.agent.systables.SysTableContollers;
import org.guanzon.appdriver.agent.systables.TransactionAttachment;
import org.guanzon.appdriver.base.GRiderCAS;
import org.guanzon.appdriver.base.GuanzonException;
import org.guanzon.appdriver.base.MiscReplUtil;
import org.guanzon.appdriver.base.MiscUtil;
import org.guanzon.appdriver.base.SQLUtil;
import org.guanzon.appdriver.base.WebFile;
import org.guanzon.appdriver.constant.EditMode;
import org.guanzon.appdriver.constant.RecordStatus;
import org.guanzon.appdriver.constant.UserRight;
import org.guanzon.appdriver.iface.GValidator;
import org.guanzon.appdriver.token.RequestAccess;
import org.guanzon.cas.client.model.Model_Client_Master;
import org.guanzon.cas.client.services.ClientModels;
import org.guanzon.cas.inv.InvTransCons;
import org.json.simple.JSONObject;
import org.guanzon.cas.inv.warehouse.status.InventoryCountStatus;
import org.guanzon.cas.inv.InventoryTransaction;
import org.guanzon.cas.inv.model.Model_Inv_Adjustment_Detail;
import org.guanzon.cas.inv.model.Model_Inv_Adjustment_Master;
import org.guanzon.cas.inv.services.InvModels;
import org.guanzon.cas.inv.status.InvAdjustmentStatus;
import org.guanzon.cas.inv.utility.InventoryRecompute;
import org.guanzon.cas.inv.warehouse.model.Model_Inventory_Count_Detail;
import org.guanzon.cas.inv.warehouse.model.Model_Inventory_Count_Master;
import org.guanzon.cas.inv.warehouse.report.ReportUtil;
import org.guanzon.cas.inv.warehouse.report.ReportUtilListener;
import org.guanzon.cas.inv.warehouse.services.InvWarehouseModels;
import org.guanzon.cas.inv.warehouse.status.InventoryCountPrint;
import org.guanzon.cas.inv.warehouse.validators.InventoryCountValidatorFactory;
import org.guanzon.cas.parameter.InventoryCountType;
import org.guanzon.cas.parameter.services.ParamControllers;
import org.guanzon.cas.tbjhandler.TBJEntry;
import org.guanzon.cas.tbjhandler.TBJTransaction;
import org.json.simple.JSONArray;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;
import ph.com.guanzongroup.cas.cashflow.Journal;
import ph.com.guanzongroup.cas.cashflow.model.Model_Journal_Master;
import ph.com.guanzongroup.cas.cashflow.services.CashflowControllers;
import ph.com.guanzongroup.cas.cashflow.services.CashflowModels;
import ph.com.guanzongroup.cas.cashflow.status.JournalStatus;

public class InventoryCount extends Transaction {

    private String psIndustryCode = "";
    private String psCompanyID = "";
    private String psCategorCD = "";
    private String psApprovalUser = "";
    private List<Model> paMaster;
    private boolean pbCorrectDrift = false;
    private List<TransactionAttachment> paAttachments;

    public void setIndustryID(String industryId) {
        psIndustryCode = industryId;
    }

    public void setCompanyID(String companyId) {
        psCompanyID = companyId;
    }

    public void setCategoryID(String categoryId) {
        psCategorCD = categoryId;
    }

    /**
     * Set before generateDetail()/setInclusion(). true = fix drifted Inv_Master
     * rows at entry (needs audit approval).
     */
    public void setCorrectDrift(boolean fbValue) {
        pbCorrectDrift = fbValue;
    }

    public Model_Inventory_Count_Master getMaster() {
        return (Model_Inventory_Count_Master) poMaster;
    }

    @SuppressWarnings("unchecked")
    public List<Model_Inventory_Count_Master> getMasterList() {
        return (List<Model_Inventory_Count_Master>) (List<?>) paMaster;
    }

    public Model_Inventory_Count_Master getMaster(int masterRow) {
        return (Model_Inventory_Count_Master) paMaster.get(masterRow);

    }

    @SuppressWarnings("unchecked")
    public List<Model_Inventory_Count_Detail> getDetailList() {
        return (List<Model_Inventory_Count_Detail>) (List<?>) paDetail;
    }

    public Model_Inventory_Count_Detail getDetail(int entryNo) {
        if (getMaster().getTransactionNo().isEmpty() || entryNo <= 0) {
            return null;
        }

        //autoadd detail if empty
        Model_Inventory_Count_Detail lastDetail = (Model_Inventory_Count_Detail) paDetail.get(paDetail.size() - 1);
        String stockID = lastDetail.getStockId();
        if (stockID != null && !stockID.trim().isEmpty()) {
            Model_Inventory_Count_Detail newDetail = new InvWarehouseModels(poGRider).InventoryCountDetail();
            newDetail.newRecord();
            newDetail.setTransactionNo(getMaster().getTransactionNo());
            newDetail.setEntryNo(paDetail.size() + 1);
            paDetail.add(newDetail);
        }

        Model_Inventory_Count_Detail loDetail;

        //find the detail record
        for (int lnCtr = 0; lnCtr <= paDetail.size() - 1; lnCtr++) {
            loDetail = (Model_Inventory_Count_Detail) paDetail.get(lnCtr);

            if (loDetail.getEntryNo() == entryNo) {
                return loDetail;
            }
        }

        loDetail = new InvWarehouseModels(poGRider).InventoryCountDetail();
        loDetail.newRecord();
        loDetail.setTransactionNo(getMaster().getTransactionNo());
        loDetail.setEntryNo(entryNo);
        paDetail.add(loDetail);

        return loDetail;
    }

    private TransactionAttachment TransactionAttachment()
            throws SQLException,
            GuanzonException {
        return new SysTableContollers(poGRider, null).TransactionAttachment();
    }

    private List<TransactionAttachment> TransactionAttachmentList() {
        return paAttachments;
    }

    public TransactionAttachment TransactionAttachmentList(int row) {
        return (TransactionAttachment) paAttachments.get(row);
    }

    @SuppressWarnings("unchecked")
    public List<Model_Transaction_Attachment> getAttachmentList() {
        return (List<Model_Transaction_Attachment>) (List<?>) paAttachments;
    }

    public Model_Transaction_Attachment getAttachmentList(int entryRow) {
        TransactionAttachment loAttachment = (TransactionAttachment) paAttachments.get(entryRow);
        return loAttachment.getModel();
    }

    public int getTransactionAttachmentCount() {
        if (paAttachments == null) {
            paAttachments = new ArrayList<>();
        }

        return paAttachments.size();
    }

    public JSONObject initTransaction() throws GuanzonException, SQLException {
        SOURCE_CODE = "InvC";

        poMaster = new InvWarehouseModels(poGRider).InventoryCountMaster();
        poDetail = new InvWarehouseModels(poGRider).InventoryCountDetail();
        paMaster = new ArrayList<Model>();
        paDetail = new ArrayList<Model>();
        paAttachments = new ArrayList<>();
        initSQL();

        return super.initialize();
    }

    @Override
    public void initSQL() {
        SQL_BROWSE = "SELECT"
                + " a.sTransNox"
                + ", a.dTransact"
                + ", b.sDescript"
                + ", c.sBranchNm"
                + ", a.nCounterx"
                + " FROM Inventory_Count_Master a "
                + "     LEFT JOIN Inventory_Count_Type b ON a.sInvCtrID = b.sInvCtrID"
                + "     LEFT JOIN Branch c ON a.sBranchCd = c.sBranchCd";
    }

    public JSONObject OpenTransaction(String transactionNo) throws CloneNotSupportedException, SQLException, GuanzonException {
        openTransaction(transactionNo);

        poJSON = loadAttachments();
        if (!isJSONSuccess(poJSON)) {
            poJSON = setJSON((String) poJSON.get("result"), "Unable to load transaction attachments.\n" + (String) poJSON.get("message"));
            return poJSON;
        }
        return poJSON;
    }

    public JSONObject NewTransaction() throws SQLException, GuanzonException, CloneNotSupportedException {
        poJSON = new JSONObject();
        poJSON = newTransaction();
        paAttachments = new ArrayList<>();
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }

        getMaster().setIndustryId(psIndustryCode);
//        getMaster().setCompanyID(psCompanyID);
        getMaster().setCategoryId(psCategorCD);
        getMaster().setBranchCode(poGRider.getBranchCode());
        return poJSON;
    }

    public JSONObject SaveTransaction() throws SQLException, GuanzonException, CloneNotSupportedException {
        JSONObject loJSON = new JSONObject();
        loJSON = saveTransaction();

        if (!"success".equals((String) loJSON.get("result"))) {
//            poGRider.rollbackTrans();
            return loJSON;
        }
        OpenTransaction(getMaster().getTransactionNo());
        return loJSON;
    }

    @Override
    public JSONObject saveOthers() {

        //assign other info on attachment
        for (int lnCtr = 0; lnCtr <= getTransactionAttachmentCount() - 1; lnCtr++) {
            TransactionAttachmentList(lnCtr).getModel().setSourceNo(getMaster().getTransactionNo());
            TransactionAttachmentList(lnCtr).getModel().setSourceCode(getSourceCode());
            TransactionAttachmentList(lnCtr).getModel().setBranchCode(getMaster().getBranchCode());
            TransactionAttachmentList(lnCtr).getModel().setImagePath(System.getProperty("sys.default.path.temp.attachments"));

            String lsOriginalFileName = TransactionAttachmentList(lnCtr).getModel().getFileName();
            //Check existing file name in database
            if (EditMode.ADDNEW == TransactionAttachmentList(lnCtr).getModel().getEditMode()) {
                int lnCopies = 0;
                String fsFilePath = TransactionAttachmentList(lnCtr).getModel().getImagePath() + "/" + TransactionAttachmentList(lnCtr).getModel().getFileName();
                String lsNewFileName = TransactionAttachmentList(lnCtr).getModel().getFileName();
                try {
                    while ("error".equals((String) checkExistingFileName(lsNewFileName).get("result"))) {
                        lnCopies++;
                        //Rename the file
                        int dotIndex = TransactionAttachmentList(lnCtr).getModel().getFileName().lastIndexOf(".");
                        if (dotIndex == -1) {
                            lsNewFileName = TransactionAttachmentList(lnCtr).getModel().getFileName() + "_" + lnCopies;
                        } else {
                            lsNewFileName = TransactionAttachmentList(lnCtr).getModel().getFileName().substring(0, dotIndex) + "_" + lnCopies + TransactionAttachmentList(lnCtr).getModel().getFileName().substring(dotIndex);
                        }
                    }
                } catch (SQLException ex) {
                    Logger.getLogger(InventoryCount.class.getName()).log(Level.SEVERE, null, ex);
                } catch (GuanzonException ex) {
                    Logger.getLogger(InventoryCount.class.getName()).log(Level.SEVERE, null, ex);
                }

                if (lnCopies > 0) {
                    Path source = Paths.get(fsFilePath);
                    try {
                        // Copy file into the target directory with a new name
                        Path target = Paths.get(System.getProperty("sys.default.path.temp.attachments")).resolve(lsNewFileName);
                        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                        //check if file is existing
                        int lnChecker = 0;
                        File file = new File(TransactionAttachmentList(lnCtr).getModel().getImagePath() + "/" + lsNewFileName);
                        while (!file.exists() && lnChecker < 5) {
                            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                            System.out.println("Re-Copying... " + lnChecker);
                            lnChecker++;
                        }
                        TransactionAttachmentList(lnCtr).getModel().setFileName(lsNewFileName);
                        System.out.println("File copied successfully as " + lsNewFileName);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }

            //Upload Attachment when send status is 0
            try {
                if ("0".equals(TransactionAttachmentList(lnCtr).getModel().getSendStatus())) {
                    poJSON = uploadCASAttachments(poGRider, System.getProperty("sys.default.access.token"), lnCtr, lsOriginalFileName);
                    if ("error".equals((String) poJSON.get("result"))) {
                        return poJSON;
                    }
                }
            } catch (Exception ex) {
                Logger.getLogger(getClass().getName()).log(Level.SEVERE, MiscUtil.getException(ex), ex);
                poJSON = setJSON("error", MiscUtil.getException(ex));
                return poJSON;
            }

        }
        try {
            System.out.println("--------------------------SAVE OTHERS---------------------------------------------");
            System.out.println("Class Edit Mode : " + getEditMode());
            System.out.println("Master Edit Mode : " + getMaster().getEditMode());
            System.out.println("-----------------------------------------------------------------------");
//            for(int lnCtr = 0; lnCtr <= getDetailCount() - 1; lnCtr++){
//            System.out.println("COUNTER : " + lnCtr);
//            System.out.println("Transaction No : " + getDetail(lnCtr).getTransactionNo());
//            System.out.println("Stock ID : " + getDetail(lnCtr).getStockId());
            System.out.println("-----------------------------------------------------------------------");
//            }

            //Save Attachments
            System.out.println("-----------------------------SAVE TRANSACTION ATTACHMENT------------------------------------------");
            for (int lnCtr = 0; lnCtr <= getTransactionAttachmentCount() - 1; lnCtr++) {
                if (paAttachments.get(lnCtr).getEditMode() == EditMode.ADDNEW || paAttachments.get(lnCtr).getEditMode() == EditMode.UPDATE) {
                    paAttachments.get(lnCtr).getModel().setModifyingId(poGRider.Encrypt(poGRider.getUserID()));
                    paAttachments.get(lnCtr).getModel().setModifiedDate(poGRider.getServerDate());
                    paAttachments.get(lnCtr).setWithParentClass(true);
                    poJSON = paAttachments.get(lnCtr).saveRecord();
                    if (!isJSONSuccess(poJSON)) {
                        return poJSON;
                    }
                }
            }
            System.out.println("-----------------------------------------------------------------------");

        } catch (SQLException | GuanzonException | CloneNotSupportedException ex) {
            Logger.getLogger(getClass().getName()).log(Level.SEVERE, MiscUtil.getException(ex), ex);
            poJSON = setJSON("error", MiscUtil.getException(ex));
            return poJSON;
        }

        poJSON = setJSON("success", "success");
        return poJSON;
    }

    public JSONObject UpdateTransaction() {
        poJSON = new JSONObject();

        if (InventoryCountStatus.VERIFIED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already confirmed.");
            return poJSON;
        }

        if (InventoryCountStatus.CANCELLED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already cancelled.");
            return poJSON;
        }

        return updateTransaction();
    }

    public JSONObject UpdateTransactionCount() {
        poJSON = new JSONObject();

        if (InventoryCountStatus.VERIFIED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already verfied.");
            return poJSON;
        }

        if (InventoryCountStatus.CANCELLED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already cancelled.");
            return poJSON;
        }

        int lnNewCounter = getMaster().getCounterNo() + 1;
        getMaster().setCounterNo(lnNewCounter);

        poJSON = updateTransaction();
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }

        //prefill the new count round so the user only edits the values that differ
        for (Model loModel : paDetail) {
            Model_Inventory_Count_Detail loDetail = (Model_Inventory_Count_Detail) loModel;

            String lsStockId = loDetail.getStockId();
            if (lsStockId == null || lsStockId.trim().isEmpty()) {
                continue; //skip the blank auto-added row
            }

            switch (lnNewCounter) {
                case 1: //first count starts from system quantity on hand
                    if (loDetail.getQuantityOnHand() > 0) {
                        loDetail.setActualCounter01(loDetail.getQuantityOnHand());
                    }
                    break;

//                case 2: //second count starts from first count
//                    loDetail.setActualCounter02(loDetail.getActualCounter01());
//                    break;
//                case 3: //third count starts from second count
//                    loDetail.setActualCounter03(loDetail.getActualCounter02());
//                    break;
                default:
                    break;
            }
        }

        return poJSON;
    }

    @Override
    protected JSONObject willSave() throws SQLException {
        poJSON = new JSONObject();

        poJSON = isEntryOkay(InventoryCountStatus.OPEN);
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }
        int lnDetailCount = 0;

        for (int lnCtr = paDetail.size() - 1; lnCtr >= 0; lnCtr--) {
            Model_Inventory_Count_Detail loDetail = (Model_Inventory_Count_Detail) paDetail.get(lnCtr);
            if (loDetail.getStockId() == null || loDetail.getStockId().isEmpty()) {
                paDetail.remove(lnCtr);
            }
        }

        //assign values needed (forward pass, preserves original order)
        for (int lnCtr = 0; lnCtr < paDetail.size(); lnCtr++) {
            Model_Inventory_Count_Detail loDetail = (Model_Inventory_Count_Detail) paDetail.get(lnCtr);
            lnDetailCount++;
            loDetail.setTransactionNo(getMaster().getTransactionNo());
            loDetail.setEntryNo(lnDetailCount);
        }

        getMaster().setEntryNo(lnDetailCount);
        pdModified = poGRider.getServerDate();

        poJSON.put("result", "success");
        return poJSON;

    }

    @Override
    protected JSONObject isEntryOkay(String status) {
        psApprovalUser = "";

        poJSON = new JSONObject();
        GValidator loValidator = InventoryCountValidatorFactory.make(psIndustryCode);

        loValidator.setApplicationDriver(poGRider);
        loValidator.setTransactionStatus(status);
        loValidator.setMaster(poMaster);
        ArrayList laDetailList = new ArrayList<>(getDetailList());
        loValidator.setDetail(laDetailList);

        poJSON = loValidator.validate();
        if (poJSON.containsKey("isRequiredApproval") && Boolean.TRUE.equals(poJSON.get("isRequiredApproval"))) {
            if (poGRider.getUserLevel() <= UserRight.ENCODER) {
                poJSON = ShowDialogFX.getUserApproval(poGRider);
                if ("error".equals((String) poJSON.get("result"))) {
                    return poJSON;
                } else {
                    if (Integer.parseInt(poJSON.get("nUserLevl").toString()) <= UserRight.ENCODER) {
                        poJSON.put("result", "error");
                        poJSON.put("message", "User is not an authorized approving officer.");
                        return poJSON;
                    }
                    psApprovalUser = poJSON.get("sUserIDxx") != null
                            ? poJSON.get("sUserIDxx").toString()
                            : poGRider.getUserID();
                    setApproving(psApprovalUser);
                }
            } else {
                psApprovalUser = poGRider.getUserID();
                setApproving(poGRider.getUserID());
            }
        }
        return poJSON;
    }

    public JSONObject CloseTransaction() throws SQLException, GuanzonException, CloneNotSupportedException {
        poJSON = new JSONObject();

        if (getEditMode() != EditMode.READY) {
            poJSON.put("result", "error");
            poJSON.put("message", "No transacton was loaded.");
            return poJSON;
        }

        if (InventoryCountStatus.CONFIRMED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "success");
//            poJSON.put("message", "Transaction confirmed successfully.");
            return poJSON;
        }
        if (InventoryCountStatus.CANCELLED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already Cancelled.");
            return poJSON;
        }

        if (InventoryCountStatus.POSTED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already Posted.");
            return poJSON;
        }

        //validator
        poJSON = isEntryOkay(InventoryCountStatus.CONFIRMED);
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }
        boolean lbConfirm = true;
        String lsStatus = InventoryCountStatus.CONFIRMED;
        MatrixAuthChecker check = null;

        if (!pbWthParent) {
            //validator
            poJSON = isEntryOkay(lsStatus);
            if (!"success".equals((String) poJSON.get("result"))) {
                return poJSON;
            }

            //get the matrix return from isEntryOkey
            JSONArray loMatrix = (JSONArray) poJSON.get("matrix");

            //Check if there is a authorization request
            if (loMatrix != null) {
                //initialized MatrixAuthChecker object
                check = new MatrixAuthChecker(poGRider, SOURCE_CODE, getMaster().getTransactionNo());
                //load the current autorization matrix request
                poJSON = check.loadAuth();

                //check if loading is okey
                if (!"success".equals((String) poJSON.get("result"))) {
                    return poJSON;
                }

                //check if authorization request is already approved by all authorizing personnel
                if (!check.isAuthOkay()) {
                    //check if authorization request allows system approval
                    if (!check.isAllowSys()) {
                        //extract the JSONObject from JSONArray
                        JSONObject loJson = (JSONObject) loMatrix.get(0);

                        //check if current user is authorized to approved this transaction
                        poJSON = check.authTrans((String) loJson.get("sAuthType"), poGRider.getUserID());

                        //If not authorized/request system approval
                        if (!"success".equalsIgnoreCase((String) poJSON.get("result"))) {
                            poJSON = ShowDialogFX.getUserApproval(poGRider);
                            if ("error".equals((String) poJSON.get("result"))) {
                                return poJSON;
                            }

                            //check if approving officer is authorized
                            String lsUserIDxx = poJSON.get("sUserIDxx").toString();
                            //check if current user is authorized to approved this transaction
                            poJSON = check.authTrans((String) loJson.get("sAuthType"), lsUserIDxx);
                            //user is not authorized
                            if (!"success".equalsIgnoreCase((String) poJSON.get("result"))) {
                                return poJSON;
                            }

                            setApproving(lsUserIDxx);
                        }
                    }

                    //check if authorization request is already approved by all authorizing personnel
                    if (!check.isAuthOkay()) {
                        poGRider.beginTrans("UPDATE STATUS", "ConfirmTransaction", SOURCE_CODE, getMaster().getTransactionNo());

                        lsStatus = Character.toString((char) (64 + Integer.parseInt(lsStatus)));
                        poJSON = statusChange(poMaster.getTable(), (String) poMaster.getValue("sTransNox"), "", lsStatus, !lbConfirm, true);
                        if (!"success".equals((String) poJSON.get("result"))) {
                            poGRider.rollbackTrans();
                            return poJSON;
                        }

                        poGRider.commitTrans();

                        poJSON.put("result", "matrix");
                        return poJSON;
                    }
                }
            } //there are no authorization event request
            else {
                //Replaced script above by calling of method Arsiela 10-15-2025 09:25:01
                poJSON = seekApproval();
                if ("error".equalsIgnoreCase((String) poJSON.get("result"))) {
                    return poJSON;
                }
            }
        }

//========================================Authority Check End===============================================
        if (!pbWthParent) {
            poGRider.beginTrans("UPDATE STATUS", "Close Transaction", SOURCE_CODE, getMaster().getTransactionNo());
        }

        poJSON = statusChange(poMaster.getTable(), (String) poMaster.getValue("sTransNox"), "", lsStatus, !lbConfirm, true);

        if (!"success".equals((String) poJSON.get("result"))) {
            poGRider.rollbackTrans();
            return poJSON;
        }

        if (check != null) {
            check.postAuth();
        }

        if (!pbWthParent) {
            poGRider.commitTrans();
        }

        openTransaction(getMaster().getTransactionNo());
        poJSON = new JSONObject();

        poJSON.put("result", "success");
        return poJSON;
    }

    //Create / Update Inventory Adjustment and Journal - Added by Arsiela 12-02-2026
    private JSONObject generateInvAdjustment(String fsStatus) {
        try {
            poJSON = new JSONObject();

            String lsAdjustmentTransactionNo = MiscUtil.getNextCode("Inv_Adjustment_Master", "sTransNox", true, poGRider.getGConnection().getConnection(), poGRider.getBranchCode());
            if (lsAdjustmentTransactionNo == null || lsAdjustmentTransactionNo.isEmpty()) {
                poJSON.put("result", "error");
                poJSON.put("message", "Unable to get Adjustment Transaction No.");
                return poJSON;

            }

            Model_Inv_Adjustment_Master loMaster = new InvModels(poGRider).InventoryAdjustmentMaster();
            List<Model_Inv_Adjustment_Detail> loInvDetail = new ArrayList<>();
//            List<Model_Inv_Adjustment_Serial> loInvSerial = new ArrayList<>();

            if (InventoryCountStatus.VERIFIED.equals(fsStatus)) {
                loMaster.newRecord();
                loMaster.setBranchCode(getMaster().getBranchCode());
                loMaster.setCategoryCode(getMaster().getCategoryId());
                loMaster.setIndustryCode(getMaster().getIndustryId());
                loMaster.setCompanyId(getMaster().Branch().getCompanyId());
                loMaster.setSourceCode(SOURCE_CODE);
                loMaster.setSourceNo(getMaster().getTransactionNo());

                int lnCounterNo = getMaster().getCounterNo();
                for (Model loDetail : paDetail) {
                    Model_Inventory_Count_Detail detail = (Model_Inventory_Count_Detail) loDetail;

                    if (detail.getStockId() == null) {
                        continue;
                    }

                    //determine actual count based on which counter verify this transaction
                    Double lnActualCount = null;
                    if (lnCounterNo == 1) {
                        lnActualCount = detail.getActualCounter01();
                    } else if (lnCounterNo == 2) {
                        lnActualCount = detail.getActualCounter02();
                    } else if (lnCounterNo == 3) {
                        lnActualCount = detail.getActualCounter03();
                    }

                    if (lnActualCount == null) {
                        continue;
                    }

                    double lnQtyAdjustment = lnActualCount - detail.getQuantityOnHand() ;

                    //no variance, nothing to adjust
                    if (Math.abs(lnQtyAdjustment) < 0.0000001) {
                        continue;
                    }

                    loInvDetail.add(new InvModels(poGRider).InventoryAdjustmentDetail());
                    int lnRow = loInvDetail.size() - 1;
                    loInvDetail.get(lnRow).newRecord();
                    loInvDetail.get(lnRow).setStockId(detail.getStockId());
                    loInvDetail.get(lnRow).setSerialized(detail.Inventory().isSerialized() ? "1" : "0");
                    loInvDetail.get(lnRow).setInventoryCost(detail.Inventory().getCost().doubleValue());

                    //verified with ma'am she 12-05-2026
                    //correction maynard - c/o BR Variance Discussion by Maam Grace
                    if (lnQtyAdjustment > 0) {
                        //actual count > system qty on hand -> extra stock found -> QtyIn (positive)
                        loInvDetail.get(lnRow).setDebitQuantity(Math.abs(lnQtyAdjustment));
                    } else {
                        //system qty on hand > actual count -> stock missing -> QtyOut (positive)
                        loInvDetail.get(lnRow).setCreditQuantity(Math.abs(lnQtyAdjustment));
                    }
                }

                if (!loInvDetail.isEmpty()) {
                    lsAdjustmentTransactionNo = MiscUtil.getNextCode("Inv_Adjustment_Master", "sTransNox", true, poGRider.getGConnection().getConnection(), poGRider.getBranchCode());
                    loMaster.setTransactionNo(lsAdjustmentTransactionNo);
                    loMaster.setEntryNo(loInvDetail.size());
                    poJSON = loMaster.saveRecord();
                    if (!isJSONSuccess(poJSON)) {
                        return poJSON;
                    }

                    for (int lnCtr = 0; lnCtr < loInvDetail.size(); lnCtr++) {
                        loInvDetail.get(lnCtr).setTransactionNo(lsAdjustmentTransactionNo);
                        loInvDetail.get(lnCtr).setEntryNo(lnCtr + 1);
                        poJSON = loInvDetail.get(lnCtr).saveRecord();
                        if (!isJSONSuccess(poJSON)) {
                            return poJSON;
                        }
                    }
                }

            } else {
                if (!getMaster().InventoryCountType().isAllowBalanceForward()) {
                    poJSON.put("result", "success");
                    return poJSON;
                }

                //Update Inv_Adjustment_Master
                String lsTransNo = "";
                String lsSQL = MiscUtil.addCondition(MiscUtil.makeSelect(loMaster),
                        " sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo())
                        + " AND sSourceCd =  " + SQLUtil.toSQL(SOURCE_CODE));
                System.out.println("Execute SQL : " + lsSQL);
                ResultSet loRS = poGRider.executeQuery(lsSQL);
                if (MiscUtil.RecordCount(loRS) > 0L) {
                    loRS.beforeFirst();
                    if (loRS.next()) {
                        lsTransNo = loRS.getString("sTransNox");
                    }
                }
                MiscUtil.close(loRS);

                if (lsTransNo != null && !"".equals(lsTransNo)) {
                    poJSON = loMaster.openRecord(lsTransNo);
                    if (!isJSONSuccess(poJSON)) {
                        return poJSON;
                    }

                    if (InventoryCountStatus.CANCELLED.equals(fsStatus)) {
                        poJSON = loMaster.updateRecord();
                        if (!isJSONSuccess(poJSON)) {
                            return poJSON;
                        }

                        loMaster.setTransactionStatus(InvAdjustmentStatus.VOID);
                        poJSON = loMaster.saveRecord();
                        if (!isJSONSuccess(poJSON)) {
                            return poJSON;
                        }
                    } else {
                        loInvDetail = new ArrayList<>();

                        //Update Inventory Transaction
                        int lnRow = loMaster.getEntryNo();
                        Model_Inv_Adjustment_Detail loDetail = new InvModels(poGRider).InventoryAdjustmentDetail();
                        InventoryTransaction loTransDebit = new InventoryTransaction(poGRider);
                        InventoryTransaction loTransCredit = new InventoryTransaction(poGRider);  //generate ledger
                        loTransCredit.InventoryAdjustment(lsTransNo, (Date) loMaster.getTransactionDate(), true);
                        loTransDebit.InventoryAdjustment(lsTransNo, (Date) loMaster.getTransactionDate(), false);
                        while (lnRow > 0) {
                            poJSON = loDetail.openRecord(lsTransNo, lnRow);
                            if (!isJSONSuccess(poJSON)) {
                                return poJSON;
                            }
                            if (loDetail.isReverse()) {
                                System.out.println("Inv Cost : " + loDetail.getInventoryCost());
                                loInvDetail.add(new InvModels(poGRider).InventoryAdjustmentDetail());
                                poJSON = loInvDetail.get(loInvDetail.size() - 1).openRecord(lsTransNo, lnRow);
                                if (!isJSONSuccess(poJSON)) {
                                    return poJSON;
                                }
                                //To follow serialize item
//                                if(loDetail.isSerialized()){
//                                    //populate serial
//                                    lsSQL = MiscUtil.addCondition(MiscUtil.makeSelect(new InvModels(poGRider).InventoryAdjustmentSerial()), 
//                                                            " sTransNox =  " + SQLUtil.toSQL(lsTransNo)
//                                                            +  " AND nEntryNox =  " + SQLUtil.toSQL(loDetail.getEntryNo())
//                                                            +  " AND cReversex =  " + SQLUtil.toSQL("+") //Active serial
//                                                        );
//                                    System.out.println("Execute SQL : " + lsSQL);
//                                    loRS = poGRider.executeQuery(lsSQL);
//                                    if (MiscUtil.RecordCount(loRS) > 0L) {
//                                        loRS.beforeFirst();
//                                        while (loRS.next()) {
//                                            loInvSerial.add(new InvModels(poGRider).InventoryAdjustmentSerial());
//                                            poJSON = loInvSerial.get(loInvSerial.size()-1).openRecord(lsTransNo,loDetail.getEntryNo(),loRS.getString("sSerialID"));
//                                            if(!isJSONSuccess(poJSON)){
//                                                return poJSON;
//                                            }
//                                        }
//                                    }
//                                    
//                                    MiscUtil.close(loRS);
//
//                                    List<Model_Inv_Adjustment_Serial> laSerial = loInvSerial.stream()
//                                        .filter(p -> {
//                                            try {
//                                                if (p == null || p.InventorySerial() == null) {
//                                                    return false;
//                                                }
//                                                String lsSerialStock = p.InventorySerial().getStockId();
//                                                return lsSerialStock != null && lsSerialStock.equalsIgnoreCase(loDetail.getStockId());
//                                            } catch (SQLException | GuanzonException e) {
//                                                throw new RuntimeException(e);
//                                            }
//                                        })
//                                        .collect(Collectors.toList());
//                                    for(Model_Inv_Adjustment_Serial loSerial : laSerial) {
//                                        if(loSerial.isReverse() && loSerial.InventorySerial().getStockId().equals(loDetail.getStockId())){ 
//                                            String lsWareHouseId = loSerial.InventorySerial().getWarehouseId();
//                                            if(lsWareHouseId == null){
//                                                lsWareHouseId = "";
//                                            }
//
//                                            //get the industry code of the category to prevent conflict in inv master / inventory table industry for general category as per ma'am she 11-28-2026 
//                                            if (loDetail.getCreditQuantity()> 0) {
//                                                loTransCredit.addSerial(loMaster.Category().getIndustryCode(), loSerial.getSerialId(), false, loDetail.getInventoryCost(), lsWareHouseId);        
//                                            } else {
//                                                loTransDebit.addSerial(loMaster.Category().getIndustryCode(), loSerial.getSerialId(), false, loDetail.getInventoryCost(), lsWareHouseId);     
//                                            }
//
//                                        }
//                                    }
//                                } else {
                                if (loDetail.getCreditQuantity() > 0.00) {
                                    loTransCredit.addDetail(poGRider.getIndustry(), loDetail.getStockId(),
                                            "0",
                                            loDetail.getCreditQuantity(),
                                            0,
                                            loDetail.getInventoryCost());
                                } else {
                                    loTransDebit.addDetail(poGRider.getIndustry(), loDetail.getStockId(),
                                            "0",
                                            loDetail.getDebitQuantity(),
                                            0,
                                            loDetail.getInventoryCost());
                                }
//                                }
                            }

                            lnRow--;
                        }

                        loTransCredit.saveTransaction();
                        loTransDebit.saveTransaction();

                        //Generate Journal
                        poJSON = generateJournal(InvAdjustmentStatus.CONFIRMED, loMaster, loInvDetail);
                        if (!isJSONSuccess(poJSON)) {
                            return poJSON;
                        }

                        poJSON = loMaster.updateRecord();
                        if (!isJSONSuccess(poJSON)) {
                            return poJSON;
                        }
                        loMaster.setTransactionStatus(InvAdjustmentStatus.CONFIRMED);
                        poJSON = loMaster.saveRecord();
                        if (!isJSONSuccess(poJSON)) {
                            return poJSON;
                        }

                    }

                }
            }
        } catch (SQLException | GuanzonException ex) {
            Logger.getLogger(getClass().getName()).log(Level.SEVERE, MiscUtil.getException(ex), ex);
            poJSON.put("result", "error");
            poJSON.put("message", MiscUtil.getException(ex));
            return poJSON;
        }

        poJSON.put("result", "success");
        return poJSON;
    }

    private JSONObject generateJournal(String fsStatus, Model_Inv_Adjustment_Master loMaster, List<Model_Inv_Adjustment_Detail> laDetail) {
        poJSON = new JSONObject();
        try {
            Double ldblCost = 0.00;
            for (int lnCtr = 0; lnCtr <= laDetail.size() - 1; lnCtr++) {
                System.out.println("Inv Cost : " + laDetail.get(lnCtr).getInventoryCost());
                if (laDetail.get(lnCtr).isReverse()) {
                    ldblCost = ldblCost + laDetail.get(lnCtr).getInventoryCost();
                }

                if (ldblCost > 0.00) {
                    break;
                }
            }

            //no journal to be created when total cost of debit / credit is 0.00
            if (ldblCost <= 0.00) {
                poJSON = setJSON("success", "success");
                return poJSON;
            }

            Journal loJournal = new CashflowControllers(poGRider, logwrapr).Journal();
            poJSON = loJournal.InitTransaction();
            if (!isJSONSuccess(poJSON)) {
                return poJSON;
            }
            if (fsStatus.equals(InvAdjustmentStatus.CONFIRMED)) {
                poJSON = loJournal.NewTransaction();
                if (!isJSONSuccess(poJSON)) {
                    return poJSON;
                }

                Date ldServerDate = poGRider.getServerDate();

                //Retrieve TBJ
                //retreiving using column index
                JSONObject jsonmaster = new JSONObject();
                for (int lnCtr = 1; lnCtr <= loMaster.getColumnCount(); lnCtr++) {
                    System.out.println(loMaster.getColumn(lnCtr) + " ->> " + loMaster.getValue(lnCtr));
                    jsonmaster.put(loMaster.getColumn(lnCtr), loMaster.getValue(lnCtr));
                }

                JSONArray jsondetails = new JSONArray();
                JSONObject jsondetail = new JSONObject();
                for (int lnCtr = 0; lnCtr <= laDetail.size() - 1; lnCtr++) {
                    if (laDetail.get(lnCtr).isReverse()) {
                        jsondetail = new JSONObject();
                        for (int lnCol = 1; lnCol <= laDetail.get(lnCtr).getColumnCount(); lnCol++) {
                            System.out.println(laDetail.get(lnCtr).getColumn(lnCol) + " ->> " + laDetail.get(lnCtr).getValue(lnCol));
                            jsondetail.put(laDetail.get(lnCtr).getColumn(lnCol), laDetail.get(lnCtr).getValue(lnCol));
                        }
                        jsondetails.add(jsondetail);
                    }
                }

                jsondetail = new JSONObject();
                jsondetail.put("Inv_Adjustment_Master", jsonmaster);
                jsondetail.put("Inv_Adjustment_Detail", jsondetails);

                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
                String date = sdf.format(ldServerDate);

                TBJTransaction tbj = new TBJTransaction(InvTransCons.INVENTORY_ADJUSTMENT, loMaster.getIndustryCode(), loMaster.getCategoryCode());
                tbj.setGRiderCAS(poGRider);
                tbj.setData(jsondetail);
                jsonmaster = tbj.processRequest();
                int lnRow = 0;
                Double ldblCredit = 0.00;
                Double ldblDebit = 0.00;
                if (jsonmaster.get("result").toString().equalsIgnoreCase("success")) {
                    List<TBJEntry> xlist = tbj.getJournalEntries();
                    for (TBJEntry xlist1 : xlist) {
                        System.out.println("Account:" + xlist1.getAccount());
                        System.out.println("Debit:" + xlist1.getDebit());
                        System.out.println("Credit:" + xlist1.getCredit());

                        if (ldblCredit <= 0.00) {
                            ldblCredit = xlist1.getCredit();
                        }

                        if (ldblDebit <= 0.00) {
                            ldblDebit = xlist1.getDebit();
                        }

                        //Check Existing account code
                        boolean lbExist = false;
                        for (int lnCtr = 0; lnCtr < loJournal.getDetailCount(); lnCtr++) {
                            if (loJournal.Detail(lnCtr).getAccountCode() != null && !"".equals(loJournal.Detail(lnCtr).getAccountCode())) {
                                if (loJournal.Detail(lnCtr).getAccountCode().equals(xlist1.getAccount())) {
                                    ldblCredit = ldblCredit + xlist1.getCredit();
                                    ldblDebit = ldblDebit + xlist1.getDebit();
                                    lbExist = true;
                                    lnRow = lnCtr;
                                    break;
                                }
                            }
                        }

                        if (!lbExist) {
                            lnRow = loJournal.getDetailCount() - 1;
                            loJournal.AddDetail();
                        }
                        loJournal.Detail(lnRow).setForMonthOf(SQLUtil.toDate(date, SQLUtil.FORMAT_SHORT_DATE));
                        loJournal.Detail(lnRow).setAccountCode(xlist1.getAccount());
                        loJournal.Detail(lnRow).setCreditAmount(ldblCredit);
                        loJournal.Detail(lnRow).setDebitAmount(ldblDebit);

                    }
                } else {
                    System.out.println(jsonmaster.toJSONString());
                    return setJSON("error", jsonmaster.toJSONString());
                }

                //Journa Entry Master
                loJournal.Master().setAccountPerId("");
                loJournal.Master().setIndustryCode(loMaster.getIndustryCode());
                loJournal.Master().setBranchCode(loMaster.getBranchCode());
                loJournal.Master().setDepartmentId(poGRider.getDepartment());
                loJournal.Master().setTransactionDate(SQLUtil.toDate(date, SQLUtil.FORMAT_SHORT_DATE));
                loJournal.Master().setCompanyId(loMaster.getCompanyId());
                loJournal.Master().setSourceCode(getSourceCode());
                loJournal.Master().setSourceNo(loMaster.getTransactionNo());

                //Validate Journal Detail
                boolean lbValDetail = false;
                for (int lnCtr = 0; lnCtr < loJournal.getDetailCount(); lnCtr++) {
                    if (loJournal.Detail(lnCtr).getAccountCode() != null && !"".equals(loJournal.Detail(lnCtr).getAccountCode())) {
                        lbValDetail = true;
                        break;
                    }
                }

                if (!lbValDetail) {
                    poJSON = setJSON("error", "No journal detail to be save."
                            + "\nCheck TBJ Entry for default journal detail value.");
                    return poJSON;
                }

                loJournal.setWithParent(true);
                loJournal.setWithUI(false);
                poJSON = loJournal.SaveTransaction();
                if (!isJSONSuccess(poJSON)) {
                    return poJSON;
                }

                poJSON = loJournal.OpenTransaction(loJournal.Master().getTransactionNo());
                if (!isJSONSuccess(poJSON)) {
                    return poJSON;
                }

                loJournal.setWithParent(true);
                loJournal.setWithUI(false);
                poJSON = loJournal.ConfirmTransaction("ConfirmTransaction"); //Auto confirm journal
                if (!isJSONSuccess(poJSON)) {
                    return poJSON;
                }

            } else {
                //Cancel the generated Journal
                String lsJournalTransNo = getJournalTransNo(loMaster);
                if (lsJournalTransNo != null && !"".equals(lsJournalTransNo)) {
                    poJSON = loJournal.OpenTransaction(lsJournalTransNo);
                    if (!isJSONSuccess(poJSON)) {
                        return poJSON;
                    }

                    loJournal.setWithParent(true);
                    loJournal.setWithUI(false);
                    poJSON = loJournal.CancelTransaction("CancelTransaction");
                    if (!isJSONSuccess(poJSON)) {
                        return poJSON;
                    }
                }
            }

        } catch (SQLException | GuanzonException | ScriptException | CloneNotSupportedException | ParseException | NullPointerException ex) {
            Logger.getLogger(getClass().getName()).log(Level.SEVERE, MiscUtil.getException(ex), ex);
            return setJSON("error", MiscUtil.getException(ex));
        }

        poJSON = setJSON("success", "success");
        return poJSON;
    }

    private String getJournalTransNo(Model_Inv_Adjustment_Master loMaster) {
        String lsTransNo = "";
        try {
            Model_Journal_Master loObj = new CashflowModels(poGRider).Journal_Master();
            String lsSQL = MiscUtil.addCondition(MiscUtil.makeSelect(loObj),
                    " sSourceNo = " + SQLUtil.toSQL(loMaster.getTransactionNo())
                    + " AND sSourceCD = " + SQLUtil.toSQL(getSourceCode())
                    + " AND sIndstCdx = " + SQLUtil.toSQL(loMaster.getIndustryCode())
                    + " AND sCompnyCd = " + SQLUtil.toSQL(loMaster.getCompanyId())
                    + " AND cTranStat != " + SQLUtil.toSQL(JournalStatus.CANCELLED)
                    + " AND cTranStat != " + SQLUtil.toSQL(JournalStatus.VOID)
            );
            System.out.println("Executing SQL: " + lsSQL);
            ResultSet loRS = poGRider.executeQuery(lsSQL);
            if (MiscUtil.RecordCount(loRS) > 0) {
                if (loRS.next()) {
                    lsTransNo = loRS.getString("sTransNox");
                }
            }
            MiscUtil.close(loRS);
        } catch (SQLException ex) {
            System.out.println("No record loaded.");
            Logger.getLogger(getClass().getName()).log(Level.SEVERE, MiscUtil.getException(ex), ex);
        }

        return lsTransNo;
    }

    public JSONObject VerifyTransaction() throws SQLException, GuanzonException, CloneNotSupportedException {
        poJSON = new JSONObject();

//        if (getEditMode() != EditMode.UPDATE) {
//            poJSON.put("result", "error");
//            poJSON.put("message", "No transacton was loaded.");
//            return poJSON;
//        }
        if (getMaster().getCounterNo() <= 0) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction count is not started.");
            return poJSON;
        }
        if (InventoryCountStatus.CANCELLED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already Cancelled.");
            return poJSON;
        }

        if (InventoryCountStatus.VERIFIED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already verified.");
            return poJSON;
        }

        //validator
        poJSON = isEntryOkay(InventoryCountStatus.VERIFIED);
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }

        boolean lbConfirm = true;
        String lsStatus = InventoryCountStatus.VERIFIED;
        MatrixAuthChecker check = null;

        if (!pbWthParent) {
            //validator
            poJSON = isEntryOkay(lsStatus);
            if (!"success".equals((String) poJSON.get("result"))) {
                return poJSON;
            }

            //get the matrix return from isEntryOkey
            JSONArray loMatrix = (JSONArray) poJSON.get("matrix");

            //Check if there is a authorization request
            if (loMatrix != null) {
                //initialized MatrixAuthChecker object
                check = new MatrixAuthChecker(poGRider, SOURCE_CODE, getMaster().getTransactionNo());
                //load the current autorization matrix request
                poJSON = check.loadAuth();

                //check if loading is okey
                if (!"success".equals((String) poJSON.get("result"))) {
                    return poJSON;
                }

                //check if authorization request is already approved by all authorizing personnel
                if (!check.isAuthOkay()) {
                    //check if authorization request allows system approval
                    if (!check.isAllowSys()) {
                        //extract the JSONObject from JSONArray
                        JSONObject loJson = (JSONObject) loMatrix.get(0);

                        //check if current user is authorized to approved this transaction
                        poJSON = check.authTrans((String) loJson.get("sAuthType"), poGRider.getUserID());

                        //If not authorized/request system approval
                        if (!"success".equalsIgnoreCase((String) poJSON.get("result"))) {
                            poJSON = ShowDialogFX.getUserApproval(poGRider);
                            if ("error".equals((String) poJSON.get("result"))) {
                                return poJSON;
                            }

                            //check if approving officer is authorized
                            String lsUserIDxx = poJSON.get("sUserIDxx").toString();
                            //check if current user is authorized to approved this transaction
                            poJSON = check.authTrans((String) loJson.get("sAuthType"), lsUserIDxx);
                            //user is not authorized
                            if (!"success".equalsIgnoreCase((String) poJSON.get("result"))) {
                                return poJSON;
                            }
                        }
                    }

                    //check if authorization request is already approved by all authorizing personnel
                    if (!check.isAuthOkay()) {
                        poGRider.beginTrans("UPDATE STATUS", "Verify Transaction", SOURCE_CODE, getMaster().getTransactionNo());

                        lsStatus = Character.toString((char) (64 + Integer.parseInt(lsStatus)));
                        poJSON = statusChange(poMaster.getTable(), (String) poMaster.getValue("sTransNox"), "", lsStatus, !lbConfirm, true);
                        if (!"success".equals((String) poJSON.get("result"))) {
                            poGRider.rollbackTrans();
                            return poJSON;
                        }

                        poGRider.commitTrans();

                        poJSON.put("result", "matrix");
                        return poJSON;
                    }
                }
            } //there are no authorization event request
            else {
                //Replaced script above by calling of method Arsiela 10-15-2025 09:25:01
                poJSON = seekApproval();
                if ("error".equalsIgnoreCase((String) poJSON.get("result"))) {
                    return poJSON;
                }
            }
        }

//========================================Authority Check End===============================================
        if (!pbWthParent) {
            poGRider.beginTrans("UPDATE STATUS", "Verify  Transaction", SOURCE_CODE, getMaster().getTransactionNo());
        }

        poJSON = statusChange(poMaster.getTable(), (String) poMaster.getValue("sTransNox"), "", lsStatus, !lbConfirm, true);

        if (!"success".equals((String) poJSON.get("result"))) {
            poGRider.rollbackTrans();
            return poJSON;
        }
        Model_Inventory_Count_Master loMaster = (Model_Inventory_Count_Master) this.poMaster;
        loMaster.updateRecord();
        loMaster.setTransactionStatus(lsStatus);

        JSONObject loSave = loMaster.saveRecord();
        if (!"success".equals((String) loSave.get("result"))) {
            poGRider.rollbackTrans();
            return loSave;
        }
        if (getMaster().InventoryCountType().isAllowBalanceForward()) {
            //Added by Arsiela 12-03-2026
            poJSON = generateInvAdjustment(lsStatus);
            if (!"success".equals((String) poJSON.get("result"))) {
                poGRider.rollbackTrans();
                return poJSON;
            }

            //entry of adjustment
//            int lnCounterNo = getMaster().getCounterNo();
//            String lsAdjustmentTransactionNo = MiscUtil.getNextCode("Inventory_Adjustment", "sTransNox", true, poGRider.getGConnection().getConnection(), poGRider.getBranchCode());
//            if (lsAdjustmentTransactionNo == null || lsAdjustmentTransactionNo.isEmpty()) {
//                poJSON.put("result", "error");
//                poJSON.put("message", "Unable to get Adjustment Transaction No.");
//                poGRider.rollbackTrans();
//                return poJSON;
//
//            }
//            for (Model loDetail : paDetail) {
//                Model_Inventory_Count_Detail detail = (Model_Inventory_Count_Detail) loDetail;
////                
////                detail.updateRecord();
////                JSONObject loDetailResult = detail.saveRecord();
////                if (!"success".equals((String) loDetailResult.get("result"))) {
////                    poGRider.rollbackTrans();
////                    return loDetailResult;
////                }
//
//                if (detail.getStockId() == null) {
//                    continue;
//                }
//
//                //determine actual count based on which counter verify this transaction
//                Double lnActualCount = null;
//                if (lnCounterNo == 1) {
//                    lnActualCount = detail.getActualCounter01();
//                } else if (lnCounterNo == 2) {
//                    lnActualCount = detail.getActualCounter02();
//                } else if (lnCounterNo == 3) {
//                    lnActualCount = detail.getActualCounter03();
//                }
//
//                if (lnActualCount == null) {
//                    continue;
//                }
//
//                double lnQtyAdjustment = detail.getQuantityOnHand() - lnActualCount;
//
//                //no variance, nothing to adjust
//                if (Math.abs(lnQtyAdjustment) < 0.0000001) {
//                    continue;
//                }
//
//                //initialize adjustment 
//                Model_Inventory_Adjustment loAdjustment = new InvWarehouseModels(poGRider).InventoryAdjustment();
//                loAdjustment.newRecord();
//                loAdjustment.setTransactionNo(lsAdjustmentTransactionNo);
//                loAdjustment.setSourceCode(SOURCE_CODE);
//                loAdjustment.setSourceNo(getMaster().getTransactionNo());
//                loAdjustment.setPartsID(detail.getStockId());
//                if (lnQtyAdjustment < 0) {
//                    //actual count > system qty on hand -> extra stock found -> QtyIn (positive)
//                    loAdjustment.setQtyIn(-lnQtyAdjustment);
//                } else {
//                    //system qty on hand > actual count -> stock missing -> QtyOut (positive)
//                    loAdjustment.setQtyOut(lnQtyAdjustment);
//                }
//
//                JSONObject loAdjustmentResult = loAdjustment.saveRecord();
//                if (!"success".equals((String) loAdjustmentResult.get("result"))) {
//                    poGRider.rollbackTrans();
//                    return loAdjustmentResult;
//                }
//            }
        }
        if (check != null) {
            check.postAuth();
        }
        if (!pbWthParent) {
            poGRider.commitTrans();
        }

        openTransaction(getMaster().getTransactionNo());
        poJSON = new JSONObject();

        poJSON.put("result", "success");
        return poJSON;
    }

    public JSONObject PostTransaction() throws SQLException, GuanzonException, CloneNotSupportedException {
        poJSON = new JSONObject();
//
//        if (!getMaster().InventoryCountType().isAllowBalanceForward()) {
//            poJSON.put("result", "success");
//            return poJSON;
//        }
//        //must be equal to auto post
//        if (!getMaster().getCutOff().equals((Date) poGRider.getServerDate())) {
//            poJSON.put("result", "success");
//            return poJSON;
//        }
        if (InventoryCountStatus.POSTED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "success");
            poJSON.put("message", "Transaction was already posted.");
            return poJSON;
        }

        //validator
        poJSON = isEntryOkay(InventoryCountStatus.POSTED);
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }
        poGRider.beginTrans("UPDATE STATUS", "Post Transaction", SOURCE_CODE, getMaster().getTransactionNo());

        poMaster.updateRecord();
        poMaster.setValue("dCutOffxx", poGRider.getServerDate());
        poMaster.saveRecord();
        poJSON = statusChange(poMaster.getTable(),
                (String) poMaster.getValue("sTransNox"),
                "Post Transaction",
                InventoryCountStatus.POSTED,
                false, true);
        if ("error".equals((String) poJSON.get("result"))) {
            poGRider.rollbackTrans();
            return poJSON;
        }

        //Added by Arsiela 12-03-2026
        poJSON = generateInvAdjustment(InventoryCountStatus.POSTED);
        if (!"success".equals((String) poJSON.get("result"))) {
            poGRider.rollbackTrans();
            return poJSON;
        }

//        String lsSQL = " SELECT "
//                + " a.sTransNox"
//                + ", a.dTransact"
//                + ", a.sPartsIDx"
//                + ", a.sSourceNo"
//                + ", a.sSourceCd "
//                + " FROM Inventory_Adjustment a ";
//        lsSQL = MiscUtil.addCondition(lsSQL, " a.sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
//        lsSQL = MiscUtil.addCondition(lsSQL, " a.sSourceCd =  " + SQLUtil.toSQL(SOURCE_CODE));
//        System.out.println("Execute SQL : " + lsSQL);
//        ResultSet loRS = poGRider.executeQuery(lsSQL);
//        try {
//            if (MiscUtil.RecordCount(loRS) > 0L) {
//                InventoryTransaction loTransDebit = new InventoryTransaction(poGRider);
//                InventoryTransaction loTransCredit = new InventoryTransaction(poGRider);  //generate ledger
//                if (loRS.next()) {
//                    loTransCredit.InventoryAdjustment(loRS.getString("sTransNox"), (Date) loRS.getDate("dTransact"), false);
//                    loTransDebit.InventoryAdjustment(loRS.getString("sTransNox"), (Date) loRS.getDate("dTransact"), true);
//                }
//                loRS.beforeFirst();
//                while (loRS.next()) {
//                    Model_Inventory_Adjustment loAdjustment = new InvWarehouseModels(poGRider).InventoryAdjustment();
//                    poJSON = loAdjustment.openRecord(loRS.getString("sTransNox"),
//                            loRS.getString("sPartsIDx"),
//                            loRS.getString("sSourceNo"),
//                            loRS.getString("sSourceCd"));
//
//                    if ("error".equals((String) poJSON.get("result"))) {
//                        poGRider.rollbackTrans();
//                        return poJSON;
//                    }
//
//                    if (loAdjustment.getQtyIn() > 0) {
//                        loTransCredit.addDetail(poGRider.getIndustry(), loAdjustment.getPartsID(),
//                                "0",
//                                loAdjustment.getQtyIn().doubleValue(),
//                                0,
//                                loAdjustment.Inventory().getCost().doubleValue());
//                    } else {
//                        loTransDebit.addDetail(poGRider.getIndustry(), loAdjustment.getPartsID(),
//                                "0",
//                                loAdjustment.getQtyOut().doubleValue(),
//                                0,
//                                loAdjustment.Inventory().getCost().doubleValue());
//                    }
//
//                    //set into close
//                    loAdjustment.setTransactionStatus(TransactionStatus.STATE_CLOSED);
//                    loAdjustment.updateRecord();
//                    loAdjustment.saveRecord();
//                }
//
//                loTransCredit.saveTransaction();
//                loTransDebit.saveTransaction();
//            }
//            MiscUtil.close(loRS);
//        } catch (SQLException | GuanzonException e) {
//            poJSON.put("result", "error");
//            poJSON.put("message", e.getMessage());
//            poGRider.rollbackTrans();
//            return poJSON;
//        }
        poGRider.commitTrans();

        JSONObject loJSON = new JSONObject();
        loJSON.put("result", "success");
        loJSON.put("message", "Transaction posted successfully.");

        openTransaction(getMaster().getTransactionNo());
        return loJSON;
    }

    public JSONObject CancelTransaction() throws SQLException, GuanzonException, CloneNotSupportedException {
        poJSON = new JSONObject();

        if (getEditMode() != EditMode.READY) {
            poJSON.put("result", "error");
            poJSON.put("message", "No transacton was loaded.");
            return poJSON;
        }
        if (InventoryCountStatus.VERIFIED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already Verified.");
            return poJSON;
        }
        if (InventoryCountStatus.CANCELLED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already Cancelled.");
            return poJSON;
        }

        if (InventoryCountStatus.POSTED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already Posted.");
            return poJSON;
        }

        //validator
        poJSON = isEntryOkay(InventoryCountStatus.CANCELLED);
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }
        boolean lbConfirm = true;
        String lsStatus = InventoryCountStatus.CANCELLED;
        MatrixAuthChecker check = null;

        if (!pbWthParent) {
            //validator
            poJSON = isEntryOkay(lsStatus);
            if (!"success".equals((String) poJSON.get("result"))) {
                return poJSON;
            }

            //get the matrix return from isEntryOkey
            JSONArray loMatrix = (JSONArray) poJSON.get("matrix");

            //Check if there is a authorization request
            if (loMatrix != null) {
                //initialized MatrixAuthChecker object
                check = new MatrixAuthChecker(poGRider, SOURCE_CODE, getMaster().getTransactionNo());
                //load the current autorization matrix request
                poJSON = check.loadAuth();

                //check if loading is okey
                if (!"success".equals((String) poJSON.get("result"))) {
                    return poJSON;
                }

                //check if authorization request is already approved by all authorizing personnel
                if (!check.isAuthOkay()) {
                    //check if authorization request allows system approval
                    if (!check.isAllowSys()) {
                        //extract the JSONObject from JSONArray
                        JSONObject loJson = (JSONObject) loMatrix.get(0);

                        //check if current user is authorized to approved this transaction
                        poJSON = check.authTrans((String) loJson.get("sAuthType"), poGRider.getUserID());

                        //If not authorized/request system approval
                        if (!"success".equalsIgnoreCase((String) poJSON.get("result"))) {
                            poJSON = ShowDialogFX.getUserApproval(poGRider);
                            if ("error".equals((String) poJSON.get("result"))) {
                                return poJSON;
                            }

                            //check if approving officer is authorized
                            String lsUserIDxx = poJSON.get("sUserIDxx").toString();
                            //check if current user is authorized to approved this transaction
                            poJSON = check.authTrans((String) loJson.get("sAuthType"), lsUserIDxx);
                            //user is not authorized
                            if (!"success".equalsIgnoreCase((String) poJSON.get("result"))) {
                                return poJSON;
                            }
                        }
                    }

                    //check if authorization request is already approved by all authorizing personnel
                    if (!check.isAuthOkay()) {
                        poGRider.beginTrans("UPDATE STATUS", "CancelTransaction", SOURCE_CODE, getMaster().getTransactionNo());

                        lsStatus = Character.toString((char) (64 + Integer.parseInt(lsStatus)));
                        poJSON = statusChange(poMaster.getTable(), (String) poMaster.getValue("sTransNox"), "", lsStatus, !lbConfirm, true);
                        if (!"success".equals((String) poJSON.get("result"))) {
                            poGRider.rollbackTrans();
                            return poJSON;
                        }

                        poGRider.commitTrans();

                        poJSON.put("result", "matrix");
                        return poJSON;
                    }
                }
            } //there are no authorization event request
            else {
                //Replaced script above by calling of method Arsiela 10-15-2025 09:25:01
                poJSON = seekApproval();
                if ("error".equalsIgnoreCase((String) poJSON.get("result"))) {
                    return poJSON;
                }
            }
        }

//========================================Authority Check End===============================================
        if (!pbWthParent) {
            poGRider.beginTrans("UPDATE STATUS", "Cancel Transaction", SOURCE_CODE, getMaster().getTransactionNo());
        }

        //Added by Arsiela 12-03-2026
        poJSON = generateInvAdjustment(lsStatus);
        if (!"success".equals((String) poJSON.get("result"))) {
            poGRider.rollbackTrans();
            return poJSON;
        }

        poJSON = statusChange(poMaster.getTable(), (String) poMaster.getValue("sTransNox"), "", lsStatus, !lbConfirm, true);

        if (!"success".equals(
                (String) poJSON.get("result"))) {
            poGRider.rollbackTrans();
            return poJSON;
        }

        if (!pbWthParent) {
            poGRider.commitTrans();
        }
        poJSON = new JSONObject();

        openTransaction(getMaster().getTransactionNo());
        poJSON.put("result", "success");
        if (lbConfirm) {
            poJSON.put("message", "Transaction cancelled successfully.");
        } else {
            poJSON.put("message", "Transaction cancellation request submitted successfully.");
        }
        return poJSON;
    }

    public JSONObject searchTransaction(String value, boolean byCode, boolean byExact) {
        try {
            String lsSQL = SQL_BROWSE;

            lsSQL = MiscUtil.addCondition(lsSQL, "a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode()));

            String lsCondition = "";
            if (psTranStat != null) {
                if (this.psTranStat.length() > 1) {
                    for (int lnCtr = 0; lnCtr <= this.psTranStat.length() - 1; lnCtr++) {
                        lsCondition = lsCondition + ", " + SQLUtil.toSQL(Character.toString(this.psTranStat.charAt(lnCtr)));
                    }
                    lsCondition = "a.cTranStat IN (" + lsCondition.substring(2) + ")";
                } else {
                    lsCondition = "a.cTranStat = " + SQLUtil.toSQL(this.psTranStat);
                }
                lsSQL = MiscUtil.addCondition(lsSQL, lsCondition);
            }
            if (!psCategorCD.isEmpty()) {
                lsSQL = MiscUtil.addCondition(lsSQL, " a.sCategrCd = " + SQLUtil.toSQL(psCategorCD));
            }

            System.out.println("Search Query is = " + lsSQL);
            poJSON = ShowDialogFX.Search(poGRider,
                    lsSQL,
                    value,
                    "Transaction No»Date»Count Type",
                    "sTransNox»dTransact»sDescript",
                    "a.sTransNox»a.dTransact»b.sDescript",
                    byExact ? (byCode ? 0 : 1) : 2);

            if (poJSON != null) {
                if ("error".equals((String) poJSON.get("result"))) {
                    return poJSON;
                }
                return OpenTransaction((String) poJSON.get("sTransNox"));

            } else {
                poJSON = new JSONObject();
                poJSON.put("result", "error");
                poJSON.put("message", "No record loaded.");
                return poJSON;

            }
        } catch (CloneNotSupportedException | SQLException | GuanzonException ex) {
            Logger.getLogger(InventoryCount.class
                    .getName()).log(Level.SEVERE, null, ex);
            poJSON = new JSONObject();
            poJSON.put("result", "error");
            poJSON.put("message", "No record loaded.");
            return poJSON;
        }
    }

    public JSONObject searchTransactionOpen(String value, boolean byCode, boolean byExact) {
        try {
            String lsSQL = SQL_BROWSE;

            lsSQL = MiscUtil.addCondition(lsSQL, "a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode()));

            String lsCondition = "";
            if (psTranStat != null) {
                if (this.psTranStat.length() > 1) {
                    for (int lnCtr = 0; lnCtr <= this.psTranStat.length() - 1; lnCtr++) {
                        lsCondition = lsCondition + ", " + SQLUtil.toSQL(Character.toString(this.psTranStat.charAt(lnCtr)));
                    }
                    lsCondition = "a.cTranStat IN (" + lsCondition.substring(2) + ")";
                } else {
                    lsCondition = "a.cTranStat = " + SQLUtil.toSQL(this.psTranStat);
                }
                lsSQL = MiscUtil.addCondition(lsSQL, lsCondition);
            }
            if (!psCategorCD.isEmpty()) {
                lsSQL = MiscUtil.addCondition(lsSQL, " a.sCategrCd = " + SQLUtil.toSQL(psCategorCD));
            }
            lsSQL = MiscUtil.addCondition(lsSQL, " a.nCounterx = " + SQLUtil.toSQL("0"));
            System.out.println("Search Query is = " + lsSQL);
            poJSON = ShowDialogFX.Search(poGRider,
                    lsSQL,
                    value,
                    "Transaction No»Date»Count Type",
                    "sTransNox»dTransact»sDescript",
                    "a.sTransNox»a.dTransact»b.sDescript",
                    byExact ? (byCode ? 0 : 1) : 2);

            if (poJSON != null) {
                if ("error".equals((String) poJSON.get("result"))) {
                    return poJSON;
                }
                return OpenTransaction((String) poJSON.get("sTransNox"));

            } else {
                poJSON = new JSONObject();
                poJSON.put("result", "error");
                poJSON.put("message", "No record loaded.");
                return poJSON;

            }
        } catch (CloneNotSupportedException | SQLException | GuanzonException ex) {
            Logger.getLogger(InventoryCount.class
                    .getName()).log(Level.SEVERE, null, ex);
            poJSON = new JSONObject();
            poJSON.put("result", "error");
            poJSON.put("message", "No record loaded.");
            return poJSON;
        }
    }

//    public JSONObject loadTransactionList(String value, String column)
//            throws SQLException, GuanzonException, CloneNotSupportedException {
//
////        if (psIndustryCode.isEmpty()) {
////            poJSON.put("result", "error");
////            poJSON.put("message", "I is not set");
////            return poJSON;
////        }
//        paMaster.clear();
//        initSQL();
//        String lsSQL = SQL_BROWSE;
//        String lsCondition = "";
//        if (psTranStat != null) {
//            if (this.psTranStat.length() > 1) {
//                for (int lnCtr = 0; lnCtr <= this.psTranStat.length() - 1; lnCtr++) {
//                    lsCondition = lsCondition + ", " + SQLUtil.toSQL(Character.toString(this.psTranStat.charAt(lnCtr)));
//                }
//                lsCondition = "a.cTranStat IN (" + lsCondition.substring(2) + ")";
//            } else {
//                lsCondition = "a.cTranStat = " + SQLUtil.toSQL(this.psTranStat);
//            }
//            lsSQL = MiscUtil.addCondition(lsSQL, lsCondition);
//        }
//
//        if (value != null && !value.isEmpty()) {
//            //a.sTransNox/e.sBranchNm #Posting/d.sBranchNm #Confirmation
//            lsSQL = MiscUtil.addCondition(lsSQL, column + " LIKE " + SQLUtil.toSQL(value + "%"));
//        }
//
//        if (!psIndustryCode.isEmpty()) {
//            lsSQL = MiscUtil.addCondition(lsSQL, "a.sIndstCdx = " + SQLUtil.toSQL(psIndustryCode));
//        }
//        if (!psCategorCD.isEmpty()) {
//            lsSQL = MiscUtil.addCondition(lsSQL, "a.sCategrCd = " + SQLUtil.toSQL(psCategorCD));
//        }
//
//        lsSQL = MiscUtil.addCondition(lsSQL, "a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode()));
//        ResultSet loRS = poGRider.executeQuery(lsSQL);
//        System.out.println("Load Transaction list query is " + lsSQL);
//
//        if (MiscUtil.RecordCount(loRS)
//                <= 0) {
//            poJSON.put("result", "error");
//            poJSON.put("message", "No record found.");
//            return poJSON;
//        }
//
//        while (loRS.next()) {
//            Model_Inventory_Count_Master loInventoryCount = new InvWarehouseModels(poGRider).InventoryCountMaster();
//            poJSON = loInventoryCount.openRecord(loRS.getString("sTransNox"));
//
//            if ("success".equals((String) poJSON.get("result"))) {
//                paMaster.add((Model) loInventoryCount);
//            } else {
//                return poJSON;
//            }
//        }
//
//        poJSON = new JSONObject();
//        poJSON.put("result", "success");
//        return poJSON;
//    }
//    public JSONObject loadTransactionListPosting(String value, String column)
//            throws SQLException, GuanzonException, CloneNotSupportedException {
//
////        if (psIndustryCode.isEmpty()) {
////            poJSON.put("result", "error");
////            poJSON.put("message", "I is not set");
////            return poJSON;
////        }
//        paMaster.clear();
//        initSQL();
//        String lsSQL = SQL_BROWSE;
//
//        if (value != null && !value.isEmpty()) {
//            //sTransNox/dTransact/dSchedule
//            lsSQL = MiscUtil.addCondition(lsSQL, column + " LIKE " + SQLUtil.toSQL(value + "%"));
//        }
//        String lsCondition = "";
//        if (psTranStat != null) {
//            if (this.psTranStat.length() > 1) {
//                for (int lnCtr = 0; lnCtr <= this.psTranStat.length() - 1; lnCtr++) {
//                    lsCondition = lsCondition + ", " + SQLUtil.toSQL(Character.toString(this.psTranStat.charAt(lnCtr)));
//                }
//                lsCondition = "a.cTranStat IN (" + lsCondition.substring(2) + ")";
//            } else {
//                lsCondition = "a.cTranStat = " + SQLUtil.toSQL(this.psTranStat);
//            }
//            lsSQL = MiscUtil.addCondition(lsSQL, lsCondition);
//        }
//
//        if (!psIndustryCode.isEmpty()) {
//            lsSQL = MiscUtil.addCondition(lsSQL, "a.sIndstCdx = " + SQLUtil.toSQL(psIndustryCode));
//        }
//        if (!psCategorCD.isEmpty()) {
//            lsSQL = MiscUtil.addCondition(lsSQL, "a.sCategrCd = " + SQLUtil.toSQL(psCategorCD));
//        }
//
//        lsSQL = MiscUtil.addCondition(lsSQL, "a.sDestinat = " + SQLUtil.toSQL(poGRider.getBranchCode()));
//        ResultSet loRS = poGRider.executeQuery(lsSQL);
//        System.out.println("Load Transaction list query is " + lsSQL);
//
//        if (MiscUtil.RecordCount(loRS)
//                <= 0) {
//            poJSON.put("result", "error");
//            poJSON.put("message", "No record found.");
//            return poJSON;
//        }
//
//        while (loRS.next()) {
//            Model_Inventory_Count_Master loInventoryCount = new InvWarehouseModels(poGRider).InventoryCountMaster();
//            poJSON = loInventoryCount.openRecord(loRS.getString("sTransNox"));
//
//            if ("success".equals((String) poJSON.get("result"))) {
//                paMaster.add((Model) loInventoryCount);
//            } else {
//                return poJSON;
//            }
//        }
//
//        poJSON = new JSONObject();
//        poJSON.put("result", "success");
//        return poJSON;
//    }
    private String getCategory() {
        String lsCategory;
        switch (psIndustryCode) {
            case "01"://CP
                lsCategory = "0001";
                break;
            case "02"://MC
                lsCategory = "0003»0004";
                break;
            case "03"://Car
                lsCategory = "0005»0006";
                break;
            case "04"://Monarch
                lsCategory = "0009";
                break;
            case "05"://LP
                lsCategory = "0008";
                break;
            case "07"://Appliance
                lsCategory = "0002";
                break;
            default://Appliance
                lsCategory = "0007";
                break;

        }

        return lsCategory;
    }

    public JSONObject printRecord() throws SQLException, JRException, CloneNotSupportedException, GuanzonException {

        poJSON = new JSONObject();

//        if (InventoryCountStatus.POSTED.equals((String) poMaster.getValue("cTranStat"))) {
//            poJSON.put("result", "error");
//            poJSON.put("message", "Transaction was already posted.");
//            return poJSON;
//        }
//
//        if (InventoryCountStatus.CONFIRMED.equals((String) poMaster.getValue("cTranStat"))) {
//            poJSON.put("result", "error");
//            poJSON.put("message", "Transaction was already confirmed.");
//            return poJSON;
//        }
        if (InventoryCountStatus.CANCELLED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already cancelled.");
            return poJSON;
        }

        poJSON = isEntryOkay(InventoryCountStatus.CONFIRMED);
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }

        ReportUtil poReportJasper = new ReportUtil(poGRider);

        if (psCategorCD == null && psCategorCD.isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "Category is Required for this Transaction");
            return poJSON;
        }
        if (getMaster().getTransactionNo() == null && getMaster().getTransactionNo().isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "No record is Selected");
            return poJSON;

        }
        poJSON = OpenTransaction(getMaster().getTransactionNo());
        if ("error".equals((String) poJSON.get("result"))) {
            System.out.println("Print Record open transaction : " + (String) poJSON.get("message"));
            return poJSON;
        }

        // Attach listener
        poReportJasper.setReportListener(new ReportUtilListener() {
            @Override
            public void onReportOpen() {
                System.out.println("Report opened.");
            }

            @Override
            public void onReportClose() {
                //fetch/add if needed
                System.out.println("Report closed.");
            }

            @Override
            public void onReportPrint() {
                System.out.println("Report printing...");
                try {
                    if (pbWthParent) {
                        poGRider.beginTrans("UPDATE STATUS", "Process Transaction Print Tag", SOURCE_CODE, getMaster().getTransactionNo());
                    }

                    if (getMaster().getTransactionStatus().equals(InventoryCountStatus.OPEN)) {
                        if (!isJSONSuccess(CloseTransaction(), "Print Record",
                                "Initialize Close Transaction! ")) {
                        }
                    }

                    if (pbWthParent) {
                        poGRider.commitTrans();
                    }
                    poReportJasper.CloseReportUtil();

                } catch (SQLException | GuanzonException | CloneNotSupportedException ex) {
                    Logger.getLogger(InventoryRequestApproval.class
                            .getName()).log(Level.SEVERE, null, ex);
                    ShowMessageFX.Error("", "", ex.getMessage());
                }
            }

            @Override
            public void onReportExport() {
                System.out.println("Report exported.");
                if (!isJSONSuccess(poReportJasper.exportReportbyExcel(), "Export Record",
                        "Initialize Record Export! ")) {
                    return;
                }

//                poReportJasper.CloseReportUtil();
                //if used a model or array please create function 
            }

            @Override
            public void onReportExportPDF() {
                System.out.println("Report exported.");
//                poReportJasper.CloseReportUtil();
            }

        }
        );
        //add Parameter//c/o maam she
        //poReportJasper.addParameter("sReportNm", "Inventory Count AS OF - " + SQLUtil.dateFormat(getMaster().getTransactionDate(), SQLUtil.FORMAT_LONG_DATE));
        poReportJasper.addParameter("sReportNm", "Inventory Count");
        poReportJasper.addParameter("sBranchNm", poGRider.getBranchName());
        poReportJasper.addParameter("sAddressx", poGRider.getAddress());
//        poReportJasper.addParameter("sCompnyNm", poGRider.getClientName());
        poReportJasper.addParameter("sTransNox", getMaster().getTransactionNo());
        poReportJasper.addParameter("TransactionDate", SQLUtil.dateFormat(getMaster().getTransactionDate(), SQLUtil.FORMAT_LONG_DATE));
        poReportJasper.addParameter("sRemarksx", getMaster().getRemarks() == null ? "" : getMaster().getRemarks());
        poReportJasper.addParameter("DatePrinted", SQLUtil.dateFormat(poGRider.getServerDate(), SQLUtil.FORMAT_TIMESTAMP));
        poReportJasper.addParameter("watermarkImagePath", poGRider.getReportPath() + "images\\blank.png");

        poReportJasper.addParameter("sPrintdBy", poGRider.getClientName() == null ? "" : poGRider.getClientName());

        poReportJasper.setReportName("Inventory Count");
        poReportJasper.setJasperPath(InventoryCountPrint.getJasperReport(psIndustryCode));

        JSONObject loJSON = getEntryBy();
        String entryBy = "";
        String entryDate = "";

        if ("success".equals((String) loJSON.get("result"))) {
            entryBy = (String) loJSON.get("sCompnyNm");
            entryDate = (String) loJSON.get("sEntryDte");
        }
        String lsPreparedBy = entryBy;
        String lsPreparedByDate = entryDate;
        String lsConfirmedBy = "";
        String lsConfirmedDate = "";
        String lsVeriedBy = "";
        String lsVeriedDate = "";
        String lsPostedBy = "";
        String lsPostedDate = "";

        //Confirm By 2026-12-05 -Maam She
        String lsSQL = " SELECT sModified, dModified "
                + " FROM Transaction_Status_History "
                + " WHERE sTableNme ='Inventory_Count_Master' "
                + " AND cRefrStat = '1' AND cTranStat = '1' ORDER BY dModified DESC";
        lsSQL = MiscUtil.addCondition(lsSQL, " sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
        System.out.println("Execute SQL : " + lsSQL);
        ResultSet loRS = poGRider.executeQuery(lsSQL);

        if (MiscUtil.RecordCount(loRS) > 0L) {
            if (loRS.next()) {
                if (loRS.getString("sModified") != null && !"".equals(loRS.getString("sModified"))) {
                    lsConfirmedBy = poGRider.Decrypt(loRS.getString("sModified")) == null ? "" : getSysUser(poGRider.Decrypt(loRS.getString("sModified")));
                    LocalDateTime dModified = loRS.getObject("dModified", LocalDateTime.class);
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd-yyyy HH:mm:ss");
                    lsConfirmedDate = dModified.format(formatter);
                    System.out.println("lsConfirmedBy : " + lsConfirmedBy);
                }
            }
        }

        //Verified By 2026-12-05 -Maam She
        lsSQL = " SELECT sModified, dModified "
                + " FROM Transaction_Status_History "
                + " WHERE sTableNme ='Inventory_Count_Master' "
                + " AND cRefrStat = '2' AND cTranStat = '1' ORDER BY dModified DESC";
        lsSQL = MiscUtil.addCondition(lsSQL, " sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
        System.out.println("Execute SQL : " + lsSQL);
        loRS = poGRider.executeQuery(lsSQL);

        if (MiscUtil.RecordCount(loRS) > 0L) {
            if (loRS.next()) {
                if (loRS.getString("sModified") != null && !"".equals(loRS.getString("sModified"))) {
                    lsVeriedBy = poGRider.Decrypt(loRS.getString("sModified")) == null ? "" : getSysUser(poGRider.Decrypt(loRS.getString("sModified")));
                    LocalDateTime dModified = loRS.getObject("dModified", LocalDateTime.class);
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd-yyyy HH:mm:ss");
                    lsVeriedDate = dModified.format(formatter);
                    System.out.println("lsVeriedBy : " + lsVeriedBy);
                }
            }
        }

        //Posted By 2026-12-05 -Maam She
        lsSQL = " SELECT sModified, dModified "
                + " FROM Transaction_Status_History "
                + " WHERE sTableNme ='Inventory_Count_Master' "
                + " AND cRefrStat = '4' AND cTranStat = '1' ORDER BY dModified DESC";
        lsSQL = MiscUtil.addCondition(lsSQL, " sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
        System.out.println("Execute SQL : " + lsSQL);
        loRS = poGRider.executeQuery(lsSQL);

        if (MiscUtil.RecordCount(loRS) > 0L) {
            if (loRS.next()) {
                if (loRS.getString("sModified") != null && !"".equals(loRS.getString("sModified"))) {
                    lsPostedBy = poGRider.Decrypt(loRS.getString("sModified")) == null ? "" : getSysUser(poGRider.Decrypt(loRS.getString("sModified")));
                    LocalDateTime dModified = loRS.getObject("dModified", LocalDateTime.class);
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd-yyyy HH:mm:ss");
                    lsPostedDate = dModified.format(formatter);
                    System.out.println("lsPostedBy : " + lsPostedBy);
                }
            }
        }
        MiscUtil.close(loRS);

        poReportJasper.addParameter("PrepNme", lsPreparedBy + " - " + lsPreparedByDate);
        poReportJasper.addParameter("ConfirmNme", lsConfirmedBy + " - " + lsConfirmedDate);
        poReportJasper.addParameter("VerifiedNme", lsVeriedBy + " - " + lsVeriedDate);
        poReportJasper.addParameter("PostedNme", lsPostedBy + " - " + lsPostedDate);
        poReportJasper.addParameter("ReceivrNme", "");
        //process by ResultSet
        lsSQL = InventoryCountPrint.PrintRecordQuery();
        lsSQL = MiscUtil.addCondition(lsSQL, "InventoryCountMaster.sTransNox = " + SQLUtil.toSQL(getMaster().getTransactionNo()));

        poReportJasper.setSQLReport(lsSQL);

        System.out.println(
                "Print Data Query :" + lsSQL);

        //process by JasperCollection parse ur List / ArrayList
        //JRBeanCollectionDataSource jrRS = new JRBeanCollectionDataSource(R1data);
        //poReportJasper.setJRBeanCollectionDataSource(jrRS);
        //direct pass JasperViewer
        //         reportPrint = JasperFillManager.fillReport(poGRider.getReportPath() + psJasperPath + ".jasper",
        //                    poParamater,
        //                    yourDATA);
        //        poReportJasper.setJasperPrint(report0Print);
        poReportJasper.isAlwaysTop(false);
        poReportJasper.isWithUI(true);
        poReportJasper.isWithExport(true);
        poReportJasper.isWithExportPDF(true);
        poReportJasper.willExport(true);
        return poReportJasper.generateReport();

    }

    public JSONObject printRecordFiltered() throws SQLException, JRException, CloneNotSupportedException, GuanzonException {

        poJSON = new JSONObject();

//        if (InventoryCountStatus.POSTED.equals((String) poMaster.getValue("cTranStat"))) {
//            poJSON.put("result", "error");
//            poJSON.put("message", "Transaction was already posted.");
//            return poJSON;
//        }
//
//        if (InventoryCountStatus.CONFIRMED.equals((String) poMaster.getValue("cTranStat"))) {
//            poJSON.put("result", "error");
//            poJSON.put("message", "Transaction was already confirmed.");
//            return poJSON;
//        }
        if (InventoryCountStatus.CANCELLED.equals((String) poMaster.getValue("cTranStat"))) {
            poJSON.put("result", "error");
            poJSON.put("message", "Transaction was already cancelled.");
            return poJSON;
        }

        poJSON = isEntryOkay(InventoryCountStatus.CONFIRMED);
        if ("error".equals((String) poJSON.get("result"))) {
            return poJSON;
        }

        ReportUtil poReportJasper = new ReportUtil(poGRider);

        if (psCategorCD == null && psCategorCD.isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "Category is Required for this Transaction");
            return poJSON;
        }
        if (getMaster().getTransactionNo() == null && getMaster().getTransactionNo().isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "No record is Selected");
            return poJSON;

        }
        poJSON = OpenTransaction(getMaster().getTransactionNo());
        if ("error".equals((String) poJSON.get("result"))) {
            System.out.println("Print Record open transaction : " + (String) poJSON.get("message"));
            return poJSON;
        }

        // Attach listener
        poReportJasper.setReportListener(new ReportUtilListener() {
            @Override
            public void onReportOpen() {
                System.out.println("Report opened.");
            }

            @Override
            public void onReportClose() {
                //fetch/add if needed
                System.out.println("Report closed.");
            }

            @Override
            public void onReportPrint() {
                System.out.println("Report printing...");
                try {
                    if (pbWthParent) {
                        poGRider.beginTrans("UPDATE STATUS", "Process Transaction Print Tag", SOURCE_CODE, getMaster().getTransactionNo());
                    }

                    if (getMaster().getTransactionStatus().equals(InventoryCountStatus.OPEN)) {
                        if (!isJSONSuccess(CloseTransaction(), "Print Record",
                                "Initialize Close Transaction! ")) {
                        }
                    }

                    if (pbWthParent) {
                        poGRider.commitTrans();
                    }
                    poReportJasper.CloseReportUtil();

                } catch (SQLException | GuanzonException | CloneNotSupportedException ex) {
                    Logger.getLogger(InventoryRequestApproval.class
                            .getName()).log(Level.SEVERE, null, ex);
                    ShowMessageFX.Error("", "", ex.getMessage());
                }
            }

            @Override
            public void onReportExport() {
                System.out.println("Report exported.");
                if (!isJSONSuccess(poReportJasper.exportReportbyExcel(), "Export Record",
                        "Initialize Record Export! ")) {
                    return;
                }

//                poReportJasper.CloseReportUtil();
                //if used a model or array please create function 
            }

            @Override
            public void onReportExportPDF() {
                System.out.println("Report exported.");
//                poReportJasper.CloseReportUtil();
            }

        }
        );
        //add Parameter
        poReportJasper.addParameter("sReportNm", "Inventory Count");
        poReportJasper.addParameter("sBranchNm", poGRider.getBranchName());
        poReportJasper.addParameter("sAddressx", poGRider.getAddress());
//        poReportJasper.addParameter("sCompnyNm", getMaster().get);
        poReportJasper.addParameter("sTransNox", getMaster().getTransactionNo());
        poReportJasper.addParameter("TransactionDate", SQLUtil.dateFormat(getMaster().getTransactionDate(), SQLUtil.FORMAT_LONG_DATE));

        poReportJasper.addParameter("sRemarksx", getMaster().getRemarks() == null ? "" : getMaster().getRemarks());
        poReportJasper.addParameter("DatePrinted", SQLUtil.dateFormat(poGRider.getServerDate(), SQLUtil.FORMAT_TIMESTAMP));
        poReportJasper.addParameter("watermarkImagePath", poGRider.getReportPath() + "images\\blank.png");

        poReportJasper.addParameter("sPrintdBy", poGRider.getClientName() == null ? "" : poGRider.getClientName());

        poReportJasper.setReportName("Inventory Count");
        poReportJasper.setJasperPath(InventoryCountPrint.getJasperReport(psIndustryCode));

        JSONObject loJSON = getEntryBy();
        String entryBy = "";
        String entryDate = "";

        if ("success".equals((String) loJSON.get("result"))) {
            entryBy = (String) loJSON.get("sCompnyNm");
            entryDate = (String) loJSON.get("sEntryDte");
        }
        String lsPreparedBy = entryBy;
        String lsPreparedByDate = entryDate;
        String lsConfirmedBy = "";
        String lsConfirmedDate = "";
        String lsVeriedBy = "";
        String lsVeriedDate = "";
        String lsPostedBy = "";
        String lsPostedDate = "";

        //Confirm By 2026-12-05 -Maam She
        String lsSQL = " SELECT sModified, dModified "
                + " FROM Transaction_Status_History "
                + " WHERE sTableNme ='Inventory_Count_Master' "
                + " AND cRefrStat = '1' AND cTranStat = '1' ORDER BY dModified DESC";
        lsSQL = MiscUtil.addCondition(lsSQL, " sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
        System.out.println("Execute SQL : " + lsSQL);
        ResultSet loRS = poGRider.executeQuery(lsSQL);

        if (MiscUtil.RecordCount(loRS) > 0L) {
            if (loRS.next()) {
                if (loRS.getString("sModified") != null && !"".equals(loRS.getString("sModified"))) {
                    lsConfirmedBy = poGRider.Decrypt(loRS.getString("sModified")) == null ? "" : getSysUser(poGRider.Decrypt(loRS.getString("sModified")));
                    LocalDateTime dModified = loRS.getObject("dModified", LocalDateTime.class);
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd-yyyy HH:mm:ss");
                    lsConfirmedDate = dModified.format(formatter);
                    System.out.println("lsConfirmedBy : " + lsConfirmedBy);
                }
            }
        }

        //Verified By 2026-12-05 -Maam She
        lsSQL = " SELECT sModified, dModified "
                + " FROM Transaction_Status_History "
                + " WHERE sTableNme ='Inventory_Count_Master' "
                + " AND cRefrStat = '2' AND cTranStat = '1' ORDER BY dModified DESC";
        lsSQL = MiscUtil.addCondition(lsSQL, " sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
        System.out.println("Execute SQL : " + lsSQL);
        loRS = poGRider.executeQuery(lsSQL);

        if (MiscUtil.RecordCount(loRS) > 0L) {
            if (loRS.next()) {
                if (loRS.getString("sModified") != null && !"".equals(loRS.getString("sModified"))) {
                    lsVeriedBy = poGRider.Decrypt(loRS.getString("sModified")) == null ? "" : getSysUser(poGRider.Decrypt(loRS.getString("sModified")));
                    LocalDateTime dModified = loRS.getObject("dModified", LocalDateTime.class);
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd-yyyy HH:mm:ss");
                    lsVeriedDate = dModified.format(formatter);
                    System.out.println("lsVeriedBy : " + lsVeriedBy);
                }
            }
        }

        //Posted By 2026-12-05 -Maam She
        lsSQL = " SELECT sModified, dModified "
                + " FROM Transaction_Status_History "
                + " WHERE sTableNme ='Inventory_Count_Master' "
                + " AND cRefrStat = '4' AND cTranStat = '1' ORDER BY dModified DESC";
        lsSQL = MiscUtil.addCondition(lsSQL, " sSourceNo =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
        System.out.println("Execute SQL : " + lsSQL);
        loRS = poGRider.executeQuery(lsSQL);

        if (MiscUtil.RecordCount(loRS) > 0L) {
            if (loRS.next()) {
                if (loRS.getString("sModified") != null && !"".equals(loRS.getString("sModified"))) {
                    lsPostedBy = poGRider.Decrypt(loRS.getString("sModified")) == null ? "" : getSysUser(poGRider.Decrypt(loRS.getString("sModified")));
                    LocalDateTime dModified = loRS.getObject("dModified", LocalDateTime.class);
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd-yyyy HH:mm:ss");
                    lsPostedDate = dModified.format(formatter);
                    System.out.println("lsPostedBy : " + lsPostedBy);
                }
            }
        }
        MiscUtil.close(loRS);

        poReportJasper.addParameter("PrepNme", lsPreparedBy + " - " + lsPreparedByDate);
        poReportJasper.addParameter("ConfirmNme", lsConfirmedBy + " - " + lsConfirmedDate);
        poReportJasper.addParameter("VerifiedNme", lsVeriedBy + " - " + lsVeriedDate);
        poReportJasper.addParameter("PostedNme", lsPostedBy + " - " + lsPostedDate);
        poReportJasper.addParameter("ReceivrNme", "");
        //process by ResultSet
        lsSQL = InventoryCountPrint.PrintRecordQuery();
        lsSQL = MiscUtil.addCondition(lsSQL, "InventoryCountMaster.sTransNox = " + SQLUtil.toSQL(getMaster().getTransactionNo())
                + " HAVING nVariance <> 0 ");

        poReportJasper.setSQLReport(lsSQL);

        System.out.println("Print Data Query Filtered:" + lsSQL);

        //process by JasperCollection parse ur List / ArrayList
        //JRBeanCollectionDataSource jrRS = new JRBeanCollectionDataSource(R1data);
        //poReportJasper.setJRBeanCollectionDataSource(jrRS);
        //direct pass JasperViewer
        //         reportPrint = JasperFillManager.fillReport(poGRider.getReportPath() + psJasperPath + ".jasper",
        //                    poParamater,
        //                    yourDATA);
        //        poReportJasper.setJasperPrint(report0Print);
        poReportJasper.isAlwaysTop(false);
        poReportJasper.isWithUI(true);
        poReportJasper.isWithExport(true);
        poReportJasper.isWithExportPDF(true);
        poReportJasper.willExport(true);
        return poReportJasper.generateReport();

    }

    public boolean isJSONSuccess(JSONObject foJSON) {
        return ("success".equals((String) foJSON.get("result")) || !"error".equals((String) foJSON.get("result")));
    }

    private boolean isJSONSuccess(JSONObject loJSON, String module, String fsModule) {
        String result = (String) loJSON.get("result");
        if ("error".equals(result)) {
            String message = (String) loJSON.get("message");
            Platform.runLater(() -> {
                if (message != null) {
                    ShowMessageFX.Warning(null, module, fsModule + ": " + message);
                }
            });
            return false;
        }
        String message = (String) loJSON.get("message");

        Platform.runLater(() -> {
            if (message != null) {
                ShowMessageFX.Information(null, module, fsModule + ": " + message);
            }
        });
        return true;

    }

    public JSONObject seekApproval()
            throws SQLException, SQLException, GuanzonException {
        poJSON = new JSONObject();
        //Moved only the script for seeking of approval - Arsiela 10-15-2025 - 14:11:01

        //load authorization manager that evaluates current users authority for this process
        ActionAuthManager loAuth = new ActionAuthManager(poGRider, "cas-inv-warehouse");
        poJSON = loAuth.isAuthorized();

        //check if currenty user is authorized
        if (!((String) poJSON.get("result")).equalsIgnoreCase("true")) {
            //if not authorized, check the type type of authorization required 
            if (((String) poJSON.get("code")).equalsIgnoreCase("regular")) {
                //show process need regular authorization
                ShowMessageFX.Warning((String) poJSON.get("warning"), "Authorization Required", null);
                //get authorization from authoried personnel
                poJSON = ShowDialogFX.getUserApproval(poGRider);
                if ("error".equals((String) poJSON.get("result"))) {
                    return poJSON;
                }

                //check if approving officer is authorized
                String lsUserIDxx = poJSON.get("sUserIDxx").toString();
                int lnUserLevl = Integer.parseInt(poJSON.get("nUserLevl").toString());
                poJSON = loAuth.isAuthorized(lsUserIDxx, lnUserLevl);

                //if approving is not authorized then do not continue process
                if (!((String) poJSON.get("result")).equalsIgnoreCase("true")) {
                    ShowMessageFX.Warning((String) poJSON.get("warning"), "Authorization Required", null);
                    poJSON.put("result", "error");
                    poJSON.put("message", "User is not an authorized approving officer..");
                    return poJSON;
                }

                setApproving(lsUserIDxx);
            } //needs authorization thru authorization matrix
            else {
                //show process needs authorization through the authority matrix
                ShowMessageFX.Warning((String) poJSON.get("warning"), "Authorization Required", null);
                poJSON.put("result", "error");
                poJSON.put("message", "User is not an authorized approving officer..");
                return poJSON;
            }
        }

        poJSON.put("result", "success");
        poJSON.put("message", "success");
        return poJSON;

    }

    public void ShowStatusHistory() throws SQLException, GuanzonException, Exception {
        CachedRowSet crs = getStatusHistory();

        crs.beforeFirst();

        while (crs.next()) {
            switch (crs.getString("cRefrStat")) {
                case "":
                    crs.updateString("cRefrStat", "-");
                    break;
                case InventoryCountStatus.OPEN:
                    crs.updateString("cRefrStat", "OPEN");
                    break;
                case InventoryCountStatus.CONFIRMED:
                    crs.updateString("cRefrStat", "CONFIRMED");
                    break;
                case InventoryCountStatus.VERIFIED:
                    crs.updateString("cRefrStat", "VERIFIED");
                    break;
                case InventoryCountStatus.POSTED:
                    crs.updateString("cRefrStat", "POSTED");
                    break;
                case InventoryCountStatus.CANCELLED:
                    crs.updateString("cRefrStat", "CANCELLED");
                    break;

                default:
                    char ch = crs.getString("cRefrStat").charAt(0);
                    String stat = String.valueOf((int) ch - 64);

                    switch (stat) {
                        case InventoryCountStatus.OPEN:
                            crs.updateString("cRefrStat", "OPEN");
                            break;
                        case InventoryCountStatus.CONFIRMED:
                            crs.updateString("cRefrStat", "CONFIRMED");
                            break;
                        case InventoryCountStatus.VERIFIED:
                            crs.updateString("cRefrStat", "VERIFIED");
                            break;
                        case InventoryCountStatus.POSTED:
                            crs.updateString("cRefrStat", "POSTED");
                            break;
                        case InventoryCountStatus.CANCELLED:
                            crs.updateString("cRefrStat", "CANCELLED");
                            break;

                    }
            }
            crs.updateRow();
        }

        JSONObject loJSON = getEntryBy();
        String entryBy = "";
        String entryDate = "";

        if ("success".equals((String) loJSON.get("result"))) {
            entryBy = (String) loJSON.get("sCompnyNm");
            entryDate = (String) loJSON.get("sEntryDte");
        }

        showStatusHistoryUI("Inventory Count History", (String) poMaster.getValue("sTransNox"), entryBy, entryDate, crs);
    }

    public JSONObject getEntryBy() throws SQLException, GuanzonException {
        poJSON = new JSONObject();
        String lsEntry = "";
        String lsEntryDate = "";
        String lsSQL = " SELECT b.sModified, b.dModified "
                + " FROM Inventory_Count_Master a "
                + " LEFT JOIN xxxAuditLogMaster b ON"
                + " b.sSourceNo = a.sTransNox AND b.sEventNme LIKE 'ADD%NEW' AND b.sRemarksx = " + SQLUtil.toSQL(getMaster().getTable());
        lsSQL = MiscUtil.addCondition(lsSQL, " a.sTransNox =  " + SQLUtil.toSQL(getMaster().getTransactionNo()));
        System.out.println("Execute SQL : " + lsSQL);
        ResultSet loRS = poGRider.executeQuery(lsSQL);
        try {
            if (MiscUtil.RecordCount(loRS) > 0L) {
                if (loRS.next()) {
                    if (loRS.getString("sModified") != null && !"".equals(loRS.getString("sModified"))) {
                        if (loRS.getString("sModified").length() > 10) {
                            lsEntry = getSysUser(poGRider.Decrypt(loRS.getString("sModified")));
                        } else {
                            lsEntry = getSysUser(loRS.getString("sModified"));
                        }
                        // Get the LocalDateTime from your result set
                        LocalDateTime dModified = loRS.getObject("dModified", LocalDateTime.class);
                        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd-yyyy HH:mm:ss");
                        lsEntryDate = dModified.format(formatter);
                    }
                }
            }
            MiscUtil.close(loRS);
        } catch (SQLException e) {
            poJSON.put("result", "error");
            poJSON.put("message", e.getMessage());
            return poJSON;
        }

        poJSON.put("result", "success");
        poJSON.put("sCompnyNm", lsEntry);
        poJSON.put("sEntryDte", lsEntryDate);
        return poJSON;
    }

    public String getSysUser(String fsId) throws SQLException, GuanzonException {
        String lsEntry = "";
        String lsSQL = " SELECT IFNULL(b.sCompnyNm,'') sCompnyNm FROM xxxSysUser a "
                + " LEFT JOIN Client_Master b ON b.sClientID = a.sEmployNo ";
        lsSQL = MiscUtil.addCondition(lsSQL, " a.sUserIDxx =  " + SQLUtil.toSQL(fsId));
        System.out.println("SQL " + lsSQL);
        ResultSet loRS = poGRider.executeQuery(lsSQL);
        try {
            if (MiscUtil.RecordCount(loRS) > 0L) {
                if (loRS.next()) {
                    lsEntry = loRS.getString("sCompnyNm");
                }
            }
            MiscUtil.close(loRS);
        } catch (SQLException e) {
            poJSON.put("result", "error");
            poJSON.put("message", e.getMessage());
        }
        return lsEntry;
    }

    public JSONObject generateDetail() throws SQLException, GuanzonException, ExecutionException {
        if (getMaster().getBranchCode().isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "No Branch found.");
            return poJSON;
        }
        String lsSQL;
        // ─── Build period condition for exclusion ─────────────────────────────
        String lsPeriodCondition = "";
        switch (getMaster().InventoryCountType().getPeriod()) {
            case "M":
                lsPeriodCondition = "a.dTransact >= DATE_SUB(CURDATE(), INTERVAL 1 MONTH)";
                break;
            case "S":
                lsPeriodCondition = "a.dTransact >= DATE_SUB(CURDATE(), INTERVAL 6 MONTH)";
                break;
            case "A":
                lsPeriodCondition = "a.dTransact >= DATE_SUB(CURDATE(), INTERVAL 12 MONTH)";
                break;
            case "X":
            default:
                lsPeriodCondition = "";
                break;
        }

        // ─── Build exclusion set (stock IDs already counted in the period) ────
        Set<String> loExcludedStocks = new HashSet<>();
        //if period allow all 
        if (!lsPeriodCondition.isEmpty()) {
            lsSQL = "SELECT b.sStockIDx"
                    + " FROM Inventory_Count_Master a"
                    + " INNER JOIN Inventory_Count_Detail b ON a.sTransNox = b.sTransNox"
                    + " WHERE a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode())
                    + " AND a.cTranStat NOT IN ('3')";

            if (!lsPeriodCondition.isEmpty()) {
                lsSQL += " AND " + lsPeriodCondition;
            }

            System.out.println("Exclusion query: " + lsSQL);
            ResultSet loRSExist = poGRider.executeQuery(lsSQL);
            while (loRSExist.next()) {
                loExcludedStocks.add(loRSExist.getString("sStockIDx"));
            }
        }
        // ─── Read sample size once – used as both group count and items-per-group ─
        int lnSample = getMaster().InventoryCountType().getQuantity();

        // ─── Fetch candidate stock items from Inventory ───────────────────────
        // b.sBinNumbr and b.cClassify from Inventory table (alias b)
        // are the authoritative grouping keys for BB and C cases
        String lsIncluded = getMaster().InventoryCountType().getIncluded();

        lsSQL = "SELECT"
                + "   a.sStockIDx"
                + " , a.sBranchCd"
                + " , b.sIndstCdx"
                + " , b.sDescript"
                + " , a.nQtyOnHnd"
                + " , a.sWHouseID"
                + " , a.sLocatnID"
                + " , a.sBinNumbr" // grouping key for BB case
                + " , a.cClassify" // grouping key for C  case
                + " FROM Inv_Master a"
                + " INNER JOIN Inventory b ON a.sStockIDx = b.sStockIDx"
                + " WHERE a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode());

        if (!psIndustryCode.isEmpty()) {
            lsSQL += " AND a.sIndstCdx = " + SQLUtil.toSQL(psIndustryCode);
        }
        if (!psCategorCD.isEmpty()) {
            lsSQL += " AND b.sCategCd1 = " + SQLUtil.toSQL(psCategorCD);
        }

        // Pre-filter at DB level: only fetch rows relevant to the inclusion type
        switch (lsIncluded) {
            case "BB":
                lsSQL += " AND b.sBinNumbr IS NOT NULL AND b.sBinNumbr <> ''";
                break;
            case "C":
                lsSQL += " AND b.cClassify IS NOT NULL AND b.cClassify <> ''";
                break;
        }
        lsSQL += " AND a.cConditnx = '0'";
        lsSQL += " ORDER BY b.sDescript ASC";
        System.out.println("Candidate query: " + lsSQL);
        ResultSet loRS = poGRider.executeQuery(lsSQL);

        if (MiscUtil.RecordCount(loRS) <= 0) {
            poJSON.put("result", "error");
            poJSON.put("message", "No record found.");
            return poJSON;
        }

        // ─── Load all candidates into a list, applying exclusion filter ───────
        List<Map<String, String>> loCandidates = new ArrayList<>();
        loRS.beforeFirst();
        while (loRS.next()) {
            String lsStockId = loRS.getString("sStockIDx");
            String lsDescript = loRS.getString("sDescript");
            String lsBinNumbr = loRS.getString("sBinNumbr");
            String lsClassify = loRS.getString("cClassify");
            Object loQty = loRS.getObject("nQtyOnHnd");

            // Skip already-counted items at source
            if (loExcludedStocks.contains(lsStockId)) {
                continue;
            }

            Map<String, String> loRow = new HashMap<>();
            loRow.put("sStockIDx", lsStockId);
            loRow.put("sDescript", lsDescript != null ? lsDescript.trim() : "");
            loRow.put("sBinNumbr", lsBinNumbr != null ? lsBinNumbr : "");
            loRow.put("cClassify", lsClassify != null ? lsClassify : "");
            loRow.put("nQtyOnHnd", loQty != null ? loQty.toString() : "0.0");
            loCandidates.add(loRow);
        }

        if (loCandidates.isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "No eligible records found after applying period exclusions.");
            return poJSON;
        }

        // ─── Filter / select by inclusion type ───────────────────────────────
        List<Map<String, String>> loSelected = new ArrayList<>();
        Random loRandom = new Random();

        switch (lsIncluded) {

            case "AI": // All Items – include everything, sorted by b.sBinNumbr → b.cClassify
                loSelected.addAll(loCandidates);
                loSelected.sort(Comparator
                        .comparing((Map<String, String> r) -> r.get("sBinNumbr"))
                        .thenComparing(r -> r.get("cClassify")));
                break;

            case "BB": // Bins Only – pick N bins (lnSample), then N items per bin (lnSample)
                // Step 1: Group candidates by b.sBinNumbr (non-empty guaranteed by query pre-filter)
                Map<String, List<Map<String, String>>> loBinGroups = new LinkedHashMap<>();
                for (Map<String, String> loRow : loCandidates) {
                    loBinGroups.computeIfAbsent(loRow.get("sBinNumbr"), k -> new ArrayList<>()).add(loRow);
                }

                if (loBinGroups.isEmpty()) {
                    poJSON.put("result", "error");
                    poJSON.put("message", "No items with assigned bins found.");
                    return poJSON;
                }

                // Step 2: Shuffle distinct b.sBinNumbr values
                List<String> loBinKeys = new ArrayList<>(loBinGroups.keySet());
                Collections.shuffle(loBinKeys, loRandom);

                // lnSample = how many bins to pick; fallback to all if 0 or exceeds available
                int lnBinTarget = (lnSample <= 0 || lnSample > loBinKeys.size())
                        ? loBinKeys.size() : lnSample;
                // total items target = N bins × N items each
                int lnBinTotalTarget = lnBinTarget * lnSample;
                int lnBinTotalCount = 0;

                // Step 3: Pull bins; extend into extra bins if item target not yet reached
                for (int i = 0; i < loBinKeys.size(); i++) {
                    // Stop if bin quota met AND item target met
                    if (i >= lnBinTarget && lnBinTotalCount >= lnBinTotalTarget) {
                        break;
                    }
                    // Stop early if item target already satisfied
                    if (lnBinTotalCount >= lnBinTotalTarget) {
                        break;
                    }

                    List<Map<String, String>> loBinItems = new ArrayList<>(loBinGroups.get(loBinKeys.get(i)));
                    Collections.shuffle(loBinItems, loRandom);

                    int lnStillNeeded = lnBinTotalTarget - lnBinTotalCount;
                    int lnItemCount = (lnSample > loBinItems.size())
                            ? loBinItems.size()
                            : Math.min(lnSample, lnStillNeeded);

                    List<Map<String, String>> loSampledBinItems = new ArrayList<>(loBinItems.subList(0, lnItemCount));

                    // Sort items within each bin by b.cClassify
                    loSampledBinItems.sort(Comparator.comparing(r -> r.get("cClassify")));
                    loSelected.addAll(loSampledBinItems);
                    lnBinTotalCount += loSampledBinItems.size();
                }
                break;

            case "C": // Classified – pick N classes (lnSample), then N items per class (lnSample)
                // Step 1: Group candidates by b.cClassify (non-empty guaranteed by query pre-filter)
                Map<String, List<Map<String, String>>> loClassGroups = new LinkedHashMap<>();
                for (Map<String, String> loRow : loCandidates) {
                    loClassGroups.computeIfAbsent(loRow.get("cClassify"), k -> new ArrayList<>()).add(loRow);
                }

                if (loClassGroups.isEmpty()) {
                    poJSON.put("result", "error");
                    poJSON.put("message", "No items with assigned classification found.");
                    return poJSON;
                }

                // Step 2: Shuffle distinct b.cClassify values
                List<String> loClassKeys = new ArrayList<>(loClassGroups.keySet());
                Collections.shuffle(loClassKeys, loRandom);

                // lnSample = how many classifications to pick; fallback to all if 0 or exceeds available
                int lnClassTarget = (lnSample <= 0 || lnSample > loClassKeys.size())
                        ? loClassKeys.size() : lnSample;
                // total items target = N classes × N items each
                int lnClassTotalTarget = lnClassTarget * lnSample;
                int lnClassTotalCount = 0;

                // Step 3: Pull classes; extend into extra classes if item target not yet reached
                for (int i = 0; i < loClassKeys.size(); i++) {
                    // Stop if class quota met AND item target met
                    if (i >= lnClassTarget && lnClassTotalCount >= lnClassTotalTarget) {
                        break;
                    }
                    // Stop early if item target already satisfied
                    if (lnClassTotalCount >= lnClassTotalTarget) {
                        break;
                    }

                    List<Map<String, String>> loClassItems = new ArrayList<>(loClassGroups.get(loClassKeys.get(i)));
                    Collections.shuffle(loClassItems, loRandom);

                    int lnStillNeeded = lnClassTotalTarget - lnClassTotalCount;
                    int lnItemCount = (lnSample > loClassItems.size())
                            ? loClassItems.size()
                            : Math.min(lnSample, lnStillNeeded);

                    List<Map<String, String>> loSampledClassItems = new ArrayList<>(loClassItems.subList(0, lnItemCount));

                    // Sort items within each classification by b.sBinNumbr
                    loSampledClassItems.sort(Comparator.comparing(r -> r.get("sBinNumbr")));
                    loSelected.addAll(loSampledClassItems);
                    lnClassTotalCount += loSampledClassItems.size();
                }
                break;

            case "RX": // Random 
                Collections.shuffle(loCandidates, loRandom);

                int lnSampleSize = (lnSample <= 0 || lnSample > loCandidates.size())
                        ? loCandidates.size() : lnSample;

                loSelected = new ArrayList<>(loCandidates.subList(0, lnSampleSize));

                // Sort by b.sBinNumbr → b.cClassify for physical walkability
                loSelected.sort(Comparator
                        .comparing((Map<String, String> r) -> r.get("sBinNumbr"))
                        .thenComparing(r -> r.get("cClassify")));
                break;

            default:
                poJSON.put("result", "error");
                poJSON.put("message", "Unknown inclusion type: " + lsIncluded);
                return poJSON;
        }

        if (loSelected.isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "No items matched the selected inclusion criteria.");
            return poJSON;
        }

        // ─── Populate detail rows (final exclusion guard) ─────────────────────
        int lnCtr = 1;
        for (Map<String, String> loRow : loSelected) {
            String lsStockId = loRow.get("sStockIDx");

            Double lnQtyOnHand = Double.valueOf(loRow.get("nQtyOnHnd"));
            if (loExcludedStocks.contains(lsStockId)) {
                continue;
            }

            getDetail(lnCtr).setStockId(lsStockId);
            getDetail(lnCtr).setQuantityOnHand(lnQtyOnHand);
            lnCtr++;
        }

        if (lnCtr == 1) {
            poJSON.put("result", "error");
            poJSON.put("message", "All selected items were already counted in the current period.");
            return poJSON;
        }

        poJSON = new JSONObject();
        poJSON.put("result", "success");
        poJSON.put("message", (lnCtr - 1) + " item(s) successfully generated.");
        return poJSON;
    }

    public JSONObject searchRequestBy(String value, boolean byCode) throws SQLException, GuanzonException {
        poJSON = new JSONObject();
        Model_Client_Master loSubClass = new ClientModels(poGRider).ClientMaster();
        loSubClass.setRecordStatus(RecordStatus.ACTIVE);

        String lsSQL = "SELECT"
                + " b.sClientID,"
                + " b.sCompnyNm,"
                + " b.sLastName,"
                + " b.sFrstName,"
                + " b.sMiddName,"
                + " b.sMaidenNm"
                + " FROM Employee_Master001 a"
                + " LEFT JOIN Client_Master b ON a.sEmployID = b.sClientID"
                + "  WHERE a.cRecdStat = " + SQLUtil.toSQL(RecordStatus.ACTIVE)
                + "  AND b.sClientID <> ''";

//        lsSQL = MiscUtil.addCondition(lsSQL, "a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode()));
        System.out.println("Search Query is = " + lsSQL);
        poJSON = ShowDialogFX.Search(poGRider,
                lsSQL,
                value,
                "Employee ID»Name",
                "sClientID»sCompnyNm",
                "b.sClientID»b.sCompnyNm",
                byCode ? 0 : 1);

        if (poJSON != null) {
            if ("error".equals((String) poJSON.get("result"))) {
                return poJSON;
            }
            poJSON = loSubClass.openRecord((String) poJSON.get("sClientID"));

            if ("success".equals((String) poJSON.get("result"))) {
                getMaster().setRequestedBy(loSubClass.getClientId());
                poJSON = new JSONObject();
                poJSON.put("result", "success");
            }

            return poJSON;
        } else {
            poJSON = new JSONObject();
            poJSON.put("result", "error");
            poJSON.put("message", "No record loaded.");
            return poJSON;

        }
    }

    public JSONObject loadInventoryCountType() throws SQLException, GuanzonException {
        poJSON = new JSONObject();
        InventoryCountType loSubClass = new ParamControllers(poGRider, logwrapr).InventoryCountType();
        loSubClass.setRecordStatus(RecordStatus.ACTIVE);

        String lsSQL = MiscUtil.addCondition(loSubClass.getSQ_Browse(), "cRecdStat = " + SQLUtil.toSQL(RecordStatus.ACTIVE));
        lsSQL = MiscUtil.addCondition(lsSQL, "sIndstCdx = " + SQLUtil.toSQL(poGRider.getIndustry()));
        lsSQL = MiscUtil.addCondition(lsSQL, "sDescript = " + SQLUtil.toSQL("BRANCH AUDIT"));

        ResultSet loRS = poGRider.executeQuery(lsSQL);
        if (MiscUtil.RecordCount(loRS) <= 0) {
            poJSON.put("result", "error");
            poJSON.put("message", "No Branch Audit Inventory Count Type found. Please inform Compliance Management Dept.");
            return poJSON;
        }
        loRS.absolute(1);
        poJSON = loSubClass.openRecord(loRS.getString("sInvCtrID"));
        System.out.println("result " + (String) poJSON.get("result"));
        if ("success".equals((String) poJSON.get("result"))) {
            getMaster().setInventoryCounterID(loSubClass.getModel().getInventoryCountID());
            poJSON = new JSONObject();
            poJSON.put("result", "success");
        }
        return poJSON;
    }

    public JSONObject searchInventoryCountType(String value, boolean byCode) throws SQLException, GuanzonException {
        poJSON = new JSONObject();
        InventoryCountType loSubClass = new ParamControllers(poGRider, logwrapr).InventoryCountType();
        loSubClass.setRecordStatus(RecordStatus.ACTIVE);

        poJSON = loSubClass.searchRecord(value, byCode);

        System.out.println("result " + (String) poJSON.get("result"));
        if ("success".equals((String) poJSON.get("result"))) {

            getMaster().setInventoryCounterID(loSubClass.getModel().getInventoryCountID());
            poJSON = new JSONObject();
            poJSON.put("result", "success");
        }
        return poJSON;
    }

    public JSONObject setInclusion(String inclusionValue) throws GuanzonException, SQLException {
        if (getMaster().getInventoryCounterID().isEmpty()
                || getMaster().InventoryCountType().getIncluded() == null) {
            poJSON.put("result", "error");
            poJSON.put("message", "Please set the default rule first to continue.");
            return poJSON;
        }

        if (getMaster().getCounterNo() > 1) {
            poJSON.put("result", "error");
            poJSON.put("message", "Unable to modify generated Items");
            return poJSON;
        }

        // Check if override is already same
        if (inclusionValue.equals(getMaster().InventoryCountType().getIncluded())) {
            poJSON.put("result", "error");
            poJSON.put("message", "Unable to override same existing rule.");
            return poJSON;
        }

        if (poGRider.getUserLevel() < UserRight.SUPERVISOR) {
            poJSON = ShowDialogFX.getUserApproval(poGRider);
            if ("error".equals((String) poJSON.get("result"))) {
                return poJSON;
            } else {
                if (Integer.parseInt(poJSON.get("nUserLevl").toString()) < UserRight.SUPERVISOR) {
                    poJSON.put("result", "error");
                    poJSON.put("message", "User is not an authorized approving officer.");
                    return poJSON;
                }
                psApprovalUser = poJSON.get("sUserIDxx") != null
                        ? poJSON.get("sUserIDxx").toString()
                        : poGRider.getUserID();
            }
        }

        try {
            // ─── Step 1: Collect currently active stock IDs in paDetail ──────────
            Set<String> loCurrentStocks = new HashSet<>();
            for (int i = 0; i < paDetail.size(); i++) {
                Model_Inventory_Count_Detail loD = (Model_Inventory_Count_Detail) paDetail.get(i);
                String lsStockId = loD.getStockId();
                if (lsStockId != null && !lsStockId.trim().isEmpty()) {
                    loCurrentStocks.add(lsStockId);
                }
            }

            // ─── Step 2: Build period exclusion condition ─────────────────────────
            String lsPeriodCondition = "";
            switch (getMaster().InventoryCountType().getPeriod()) {
                case "M":
                    lsPeriodCondition = "a.dTransact >= DATE_SUB(CURDATE(), INTERVAL 1 MONTH)";
                    break;
                case "S":
                    lsPeriodCondition = "a.dTransact >= DATE_SUB(CURDATE(), INTERVAL 6 MONTH)";
                    break;
                case "A":
                    lsPeriodCondition = "a.dTransact >= DATE_SUB(CURDATE(), INTERVAL 12 MONTH)";
                    break;
                case "X":
                default:
                    lsPeriodCondition = "";
                    break;
            }

            // ─── Step 3: Build period-excluded stocks set ─────────────────────────
            Set<String> loExcludedStocks = new HashSet<>();
            if (!lsPeriodCondition.isEmpty()) {
                String lsExclusionSQL = "SELECT b.sStockIDx"
                        + " FROM Inventory_Count_Master a"
                        + " INNER JOIN Inventory_Count_Detail b ON a.sTransNox = b.sTransNox"
                        + " WHERE a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode())
                        + " AND " + lsPeriodCondition;

                ResultSet loRSExist = poGRider.executeQuery(lsExclusionSQL);
                while (loRSExist.next()) {
                    loExcludedStocks.add(loRSExist.getString("sStockIDx"));
                }
            }

            // ─── Step 4: Fetch ALL candidates from DB ────────────────────────────
            String lsSQL = "SELECT"
                    + "   a.sStockIDx"
                    + " , a.sBranchCd"
                    + " , b.sIndstCdx"
                    + " , a.sWHouseID"
                    + " , a.sLocatnID"
                    + " , a.nQtyOnHnd"
                    + " , a.sBinNumbr"
                    + " , a.cClassify"
                    + " FROM Inv_Master a"
                    + " INNER JOIN Inventory b ON a.sStockIDx = b.sStockIDx"
                    + " WHERE a.sBranchCd = " + SQLUtil.toSQL(poGRider.getBranchCode());

            if (!psIndustryCode.isEmpty()) {
                lsSQL += " AND b.sIndstCdx = " + SQLUtil.toSQL(psIndustryCode);
            }

            if (!psCategorCD.isEmpty()) {
                lsSQL += " AND b.sCategCd1 = " + SQLUtil.toSQL(psCategorCD);
            }

            // Pre-filter at DB level for BB and C
            switch (inclusionValue) {
                case "BB":
                    lsSQL += " AND a.sBinNumbr IS NOT NULL AND a.sBinNumbr <> ''";
                    break;
                case "C":
                    lsSQL += " AND a.cClassify IS NOT NULL AND a.cClassify <> ''";
                    break;
            }

            System.out.println("setInclusion candidate query: " + lsSQL);
            ResultSet loRS = poGRider.executeQuery(lsSQL);
            if (MiscUtil.RecordCount(loRS) <= 0) {
                poJSON.put("result", "error");
                poJSON.put("message", "No candidate records found.");
                return poJSON;
            }

            // ─── Step 5: Load candidates, exclude period-counted stocks ──────────
            List<Map<String, String>> loCandidates = new ArrayList<>();
            loRS.beforeFirst();
            while (loRS.next()) {
                String lsStockId = loRS.getString("sStockIDx");
                if (loExcludedStocks.contains(lsStockId)) {
                    continue;
                }

                Map<String, String> loRow = new HashMap<>();
                loRow.put("sStockIDx", lsStockId);
                loRow.put("sBinNumbr", loRS.getString("sBinNumbr") != null ? loRS.getString("sBinNumbr") : "");
                loRow.put("cClassify", loRS.getString("cClassify") != null ? loRS.getString("cClassify") : "");
                Object loQtyOnHnd = loRS.getObject("nQtyOnHnd");
                loRow.put("nQtyOnHnd", loQtyOnHnd != null ? String.valueOf(loQtyOnHnd) : "0.0");
                loCandidates.add(loRow);
            }

            if (loCandidates.isEmpty()) {
                poJSON.put("result", "error");
                poJSON.put("message", "No eligible candidates found after period exclusions.");
                return poJSON;
            }

            Random loRandom = new Random();
            List<Map<String, String>> loSelected = new ArrayList<>();

            switch (inclusionValue) {

                case "AI": {
                    loSelected.addAll(loCandidates);

                    if (loSelected.isEmpty()) {
                        poJSON.put("result", "error");
                        poJSON.put("message", "No items available for AI override.");
                        return poJSON;
                    }

                    loSelected.sort(Comparator
                            .comparing((Map<String, String> r) -> r.get("sBinNumbr"))
                            .thenComparing(r -> r.get("cClassify")));
                    break;
                }

                case "BB": {
                    // ─── Collect bins already represented in paDetail ────────────
                    Set<String> loCurrentBins = new HashSet<>();
                    for (Map<String, String> loRow : loCandidates) {
                        if (loCurrentStocks.contains(loRow.get("sStockIDx"))) {
                            loCurrentBins.add(loRow.get("sBinNumbr"));
                        }
                    }

                    // ─── Group remaining candidates by sBinNumbr ─────────────────
                    Map<String, List<Map<String, String>>> loBinGroups = new LinkedHashMap<>();
                    for (Map<String, String> loRow : loCandidates) {
                        if (!loCurrentBins.contains(loRow.get("sBinNumbr"))) {
                            loBinGroups.computeIfAbsent(
                                    loRow.get("sBinNumbr"), k -> new ArrayList<>()
                            ).add(loRow);
                        }
                    }

                    if (loBinGroups.isEmpty()) {
                        poJSON.put("result", "error");
                        poJSON.put("message", "No available bins left to override with.");
                        return poJSON;
                    }

                    // ─── Pick exactly 1 random bin → 1 random item from it ───────
                    List<String> loBinKeys = new ArrayList<>(loBinGroups.keySet());
                    Collections.shuffle(loBinKeys, loRandom);
                    String lsPickedBin = loBinKeys.get(0);

                    List<Map<String, String>> loBinItems = new ArrayList<>(loBinGroups.get(lsPickedBin));
                    Collections.shuffle(loBinItems, loRandom);
                    loSelected.add(loBinItems.get(0));
                    break;
                }

                case "C": {
                    // ─── Collect classifications already represented in paDetail ──
                    Set<String> loCurrentClasses = new HashSet<>();
                    for (Map<String, String> loRow : loCandidates) {
                        if (loCurrentStocks.contains(loRow.get("sStockIDx"))) {
                            loCurrentClasses.add(loRow.get("cClassify"));
                        }
                    }

                    // ─── Group remaining candidates by cClassify ──────────────────
                    Map<String, List<Map<String, String>>> loClassGroups = new LinkedHashMap<>();
                    for (Map<String, String> loRow : loCandidates) {
                        if (!loCurrentClasses.contains(loRow.get("cClassify"))) {
                            loClassGroups.computeIfAbsent(
                                    loRow.get("cClassify"), k -> new ArrayList<>()
                            ).add(loRow);
                        }
                    }

                    if (loClassGroups.isEmpty()) {
                        poJSON.put("result", "error");
                        poJSON.put("message", "No available classifications left to override with.");
                        return poJSON;
                    }

                    // ─── Pick exactly 1 random class → 1 random item from it ─────
                    List<String> loClassKeys = new ArrayList<>(loClassGroups.keySet());
                    Collections.shuffle(loClassKeys, loRandom);
                    String lsPickedClass = loClassKeys.get(0);

                    List<Map<String, String>> loClassItems = new ArrayList<>(loClassGroups.get(lsPickedClass));
                    Collections.shuffle(loClassItems, loRandom);
                    loSelected.add(loClassItems.get(0));
                    break;
                }

                case "RX": {
                    // ─── RX override: re-randomize from ALL eligible candidates ──────────
                    if (loCandidates.isEmpty()) {
                        poJSON.put("result", "error");
                        poJSON.put("message", "No items available for random override.");
                        return poJSON;
                    }

                    Collections.shuffle(loCandidates, loRandom);

                    int lnRandomSize = 1 + loRandom.nextInt(loCandidates.size());
                    loSelected = new ArrayList<>(loCandidates.subList(0, lnRandomSize));

                    loSelected.sort(Comparator
                            .comparing((Map<String, String> r) -> r.get("sBinNumbr"))
                            .thenComparing(r -> r.get("cClassify")));
                    break;
                }

                default: {
                    poJSON.put("result", "error");
                    poJSON.put("message", "Unknown inclusion type: " + inclusionValue);
                    return poJSON;
                }
            }

            if (loSelected.isEmpty()) {
                poJSON.put("result", "error");
                poJSON.put("message", "No replacement items found for the override.");
                return poJSON;
            }

            // ─── Reset paDetail and seed one blank row so getDetail() works ──────
            paDetail = new ArrayList<>();
            Model_Inventory_Count_Detail loSeed = new InvWarehouseModels(poGRider).InventoryCountDetail();
            loSeed.newRecord();
            loSeed.setTransactionNo(getMaster().getTransactionNo());
            loSeed.setEntryNo(1);
            paDetail.add(loSeed);

            // ─── Populate detail rows ─────────────────────────────────────────────
            int lnCtr = 0;
            for (Map<String, String> loRow : loSelected) {
                String lsStockId = loRow.get("sStockIDx");
                Double lnQtyOnHand = Double.valueOf(loRow.get("nQtyOnHnd"));
                if (loExcludedStocks.contains(lsStockId)) {
                    continue;
                }

                getDetail(lnCtr + 1).setStockId(lsStockId);
                getDetail(lnCtr + 1).setQuantityOnHand(lnQtyOnHand);
                lnCtr++;
            }

            if (lnCtr == 0) {
                poJSON.put("result", "error");
                poJSON.put("message", "All override candidates were already counted in the current period.");
                return poJSON;
            }

            getMaster().setIncluded(inclusionValue);
            poJSON = new JSONObject();
            poJSON.put("result", "success");
            poJSON.put("message", lnCtr + " item(s) successfully overridden.");
            return poJSON;

        } catch (SQLException | GuanzonException e) {
            poJSON.put("result", "error");
            poJSON.put("message", e.getMessage());
            return poJSON;
        }
    }

    public JSONObject isOfficerEmployee() throws SQLException {
        poJSON = new JSONObject();
        String userID = poGRider.getEmployeeNo();

        //check by user level
        if (poGRider.getUserLevel() >= UserRight.SUPERVISOR) {
            poJSON.put("result", "success");
        }
        if (userID == null || userID.trim().isEmpty()) {
            poJSON.put("result", "error");
            poJSON.put("message", "Invalid User ID. Please inform MIS Dept. for Account configuration.");
            return poJSON;
        }

        String lsSQL = "SELECT"
                + " a.sClientID"
                + ", a.sCompnyNm"
                + ", b.sBranchCd"
                + ", b.cEmpRankx"
                + ", c.cMainOffc"
                + " FROM Client_Master a"
                + "    LEFT JOIN Employee_Master001 b ON a.sClientID = b.sEmployID"
                + "    LEFT JOIN Branch c ON b.sBranchCd = c.sBranchCd"
                + "           WHERE (cMainOffc = '1' AND b.cEmpRankx BETWEEN '01' AND '06' "
                + "                     AND b.sEmployID = " + SQLUtil.toSQL(userID) + ")"
                + "             OR  (b.sDeptIDxx IN ('033','034','026','A008')"
                + "             AND b.sEmployID = " + SQLUtil.toSQL(userID) + ")";

        System.out.println("Employee eligibility: " + lsSQL);
        ResultSet loRS = poGRider.executeQuery(lsSQL);
        if (MiscUtil.RecordCount(loRS) <= 0) {
            poJSON.put("result", "error");
            poJSON.put("message", "User is not authorized to use this system.");
            return poJSON;
        }

        poJSON.put("result", "success");
        return poJSON;
    }
    //------------------------ATTACHMENT CODE HERE-------------------------------------------------------------------------------------

    public JSONObject loadAttachments()
            throws SQLException,
            GuanzonException {
        poJSON = new JSONObject();
        paAttachments = new ArrayList<>();

        TransactionAttachment loAttachment = new SysTableContollers(poGRider, null).TransactionAttachment();
        List loList = loAttachment.getAttachments(SOURCE_CODE, getMaster().getTransactionNo());
        for (int lnCtr = 0; lnCtr <= loList.size() - 1; lnCtr++) {
            paAttachments.add(TransactionAttachment());
            poJSON = paAttachments.get(getTransactionAttachmentCount() - 1).openRecord((String) loList.get(lnCtr));
            if ("success".equals((String) poJSON.get("result"))) {
                if (getMaster().getEditMode() == EditMode.UPDATE) {
                    poJSON = paAttachments.get(getTransactionAttachmentCount() - 1).updateRecord();
                }
                System.out.println(paAttachments.get(getTransactionAttachmentCount() - 1).getModel().getTransactionNo());
                System.out.println(paAttachments.get(getTransactionAttachmentCount() - 1).getModel().getSourceNo());
                System.out.println(paAttachments.get(getTransactionAttachmentCount() - 1).getModel().getSourceCode());
                System.out.println(paAttachments.get(getTransactionAttachmentCount() - 1).getModel().getFileName());

                //Download Attachments
                poJSON = WebFile.DownloadFile(WebFile.getAccessToken(System.getProperty("sys.default.access.token")),
                        "0032" //Constant
                        ,
                         "" //Empty
                        ,
                         paAttachments.get(getTransactionAttachmentCount() - 1).getModel().getFileName(),
                        SOURCE_CODE,
                        paAttachments.get(getTransactionAttachmentCount() - 1).getModel().getSourceNo(),
                        "");
                if ("success".equals((String) poJSON.get("result"))) {

                    poJSON = (JSONObject) poJSON.get("payload");
                    if (WebFile.Base64ToFile((String) poJSON.get("data"),
                            (String) poJSON.get("hash"),
                            System.getProperty("sys.default.path.temp.attachments") + "/",
                            (String) poJSON.get("filename"))) {
                        System.out.println("poJSON success: " + poJSON.toJSONString());
                        System.out.println("File downloaded succesfully.");
                    } else {
                        poJSON = (JSONObject) poJSON.get("error");
                        poJSON.put("result", "error");
                        System.out.println("ERROR WebFile.DownloadFile: " + poJSON.get("message"));
                        System.out.println("poJSON error WebFile.DownloadFile: " + poJSON.toJSONString());
                    }

                } else {
                    System.out.println("poJSON error WebFile.DownloadFile: " + poJSON.toJSONString());
                }
            }
        }
        return poJSON;
    }

    @Override
    public String getSourceCode() {
        return SOURCE_CODE;
    }

    private JSONObject setJSON(String fsResult, String fsMessage) {
        JSONObject loJSON = new JSONObject();
        loJSON.put("result", fsResult);
        loJSON.put("message", fsMessage);
        return loJSON;
    }

    public JSONObject addAttachment()
            throws SQLException,
            GuanzonException {
        poJSON = new JSONObject();

        if (paAttachments.isEmpty()) {
            paAttachments.add(TransactionAttachment());
            poJSON = paAttachments.get(getTransactionAttachmentCount() - 1).newRecord();
        } else {
            if (!paAttachments.get(paAttachments.size() - 1).getModel().getTransactionNo().isEmpty()) {
                paAttachments.add(TransactionAttachment());
            } else {
                poJSON = setJSON("error", "Unable to add transaction attachment.");
                return poJSON;
            }
        }
        poJSON = setJSON("success", "success");
        return poJSON;
    }

    public JSONObject removeAttachment(int fnRow) throws GuanzonException, SQLException {
        poJSON = new JSONObject();
        if (getTransactionAttachmentCount() <= 0) {
            poJSON = setJSON("error", "No transaction attachment to be removed.");
            return poJSON;
        }

        if (paAttachments.get(fnRow).getEditMode() == EditMode.ADDNEW) {
            paAttachments.remove(fnRow);
            System.out.println("Attachment :" + fnRow + " Removed");
        } else {
            paAttachments.get(fnRow).getModel().setRecordStatus(RecordStatus.INACTIVE);
            System.out.println("Attachment :" + fnRow + " Deactivate");
        }

        poJSON.put("result", "success");
        return poJSON;
    }

    public int addAttachment(String fFileName) throws SQLException, GuanzonException {
        for (int lnCtr = 0; lnCtr <= getTransactionAttachmentCount() - 1; lnCtr++) {
            if (fFileName.equals(paAttachments.get(lnCtr).getModel().getFileName())
                    && RecordStatus.INACTIVE.equals(paAttachments.get(lnCtr).getModel().getRecordStatus())) {
                paAttachments.get(lnCtr).getModel().setRecordStatus(RecordStatus.ACTIVE);
                System.out.println("Attachment :" + lnCtr + " Activate");
                return lnCtr;
            }
        }

        addAttachment();
        paAttachments.get(getTransactionAttachmentCount() - 1).getModel().setFileName(fFileName);
        paAttachments.get(getTransactionAttachmentCount() - 1).getModel().setSourceNo(getMaster().getTransactionNo());
        paAttachments.get(getTransactionAttachmentCount() - 1).getModel().setRecordStatus(RecordStatus.ACTIVE);
        return getTransactionAttachmentCount() - 1;
    }

    public void copyFile(String fsPath) {
        Path source = Paths.get(fsPath);
        Path targetDir = Paths.get(System.getProperty("sys.default.path.temp.attachments"));

        try {
            // Ensure target directory exists
            if (!Files.exists(targetDir)) {
                Files.createDirectories(targetDir);
            }

            // Copy file into the target directory
            Files.copy(source, targetDir.resolve(source.getFileName()),
                    StandardCopyOption.REPLACE_EXISTING);

            System.out.println("File copied successfully!");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public JSONObject checkExistingFileName(String fsValue) throws SQLException, GuanzonException {
        poJSON = new JSONObject();

        String lsSQL = MiscUtil.addCondition(MiscUtil.makeSelect(TransactionAttachment().getModel()), " sFileName = " + SQLUtil.toSQL(fsValue));
        System.out.println("Executing SQL: " + lsSQL);
        ResultSet loRS = poGRider.executeQuery(lsSQL);
        try {
            if (MiscUtil.RecordCount(loRS) > 0) {
                if (loRS.next()) {
                    if (loRS.getString("sFileName") != null && !"".equals(loRS.getString("sFileName"))) {
                        poJSON.put("result", "error");
                        poJSON.put("message", "File name already exist in database.\nTry changing the file name to upload.");
                    }
                }
            }
            MiscUtil.close(loRS);
        } catch (SQLException e) {
            System.out.println("No record loaded.");
        }
        return poJSON;
    }

    public JSONObject uploadCASAttachments(GRiderCAS instance, String access, int fnRow, String fsOriginalFileName) throws Exception {
        poJSON = new JSONObject();
        System.out.println("Uploading... : fsOriginalFileName : " + fsOriginalFileName);
        System.out.println("New File Name... : " + paAttachments.get(fnRow).getModel().getFileName());
        String hash;
        String lsFile = paAttachments.get(fnRow).getModel().getFileName();

        //check if new file is existing
        File file = new File(paAttachments.get(fnRow).getModel().getImagePath() + "/" + lsFile);
        if (!file.exists()) {
            //check if original file is existing
            lsFile = fsOriginalFileName;
            file = new File(paAttachments.get(fnRow).getModel().getImagePath() + "/" + lsFile);
            if (!file.exists()) {
                poJSON = setJSON("error", "Cannot locate file in " + paAttachments.get(fnRow).getModel().getImagePath() + "/" + lsFile
                        + ".\nContact system administrator for assistance.");
                return poJSON;
            }
        }

        //check if file hash is not empty
        hash = paAttachments.get(fnRow).getModel().getMD5Hash();
        if (paAttachments.get(fnRow).getModel().getMD5Hash() == null || "".equals(paAttachments.get(fnRow).getModel().getMD5Hash())) {
            hash = MiscReplUtil.md5Hash(paAttachments.get(fnRow).getModel().getImagePath() + "/" + lsFile);
        }

        JSONObject result = WebFile.UploadFile(getAccessToken(access),
                "0032",
                "",
                paAttachments.get(fnRow).getModel().getFileName(),
                instance.getBranchCode(),
                hash,
                encodeFileToBase64Binary(file),
                paAttachments.get(fnRow).getModel().getSourceCode(),
                paAttachments.get(fnRow).getModel().getSourceNo(),
                "");

        if ("error".equalsIgnoreCase((String) result.get("result"))) {
            System.out.println("Upload Error : " + result.toJSONString());
            System.out.println("Upload Error : " + paAttachments.get(fnRow).getModel().getFileName());
            poJSON = setJSON("error", "System error while uploading file " + paAttachments.get(fnRow).getModel().getFileName()
                    + ".\nContact system administrator for assistance.");
            return poJSON;
        }
        paAttachments.get(fnRow).getModel().setMD5Hash(hash);
        paAttachments.get(fnRow).getModel().setSendStatus("1");
        System.out.println("Upload Success : " + paAttachments.get(fnRow).getModel().getFileName());
        poJSON.put("result", "success");
        return poJSON;
    }

    private static String encodeFileToBase64Binary(File file) throws Exception {
        FileInputStream fileInputStreamReader = new FileInputStream(file);
        byte[] bytes = new byte[(int) file.length()];
        fileInputStreamReader.read(bytes);
        return new String(Base64.encodeBase64(bytes), "UTF-8");
    }

    private static JSONObject token = null;

    private static String getAccessToken(String access) {
        try {
            JSONParser oParser = new JSONParser();
            if (token == null) {
                token = (JSONObject) oParser.parse(new FileReader(access));
            }

            Calendar current_date = Calendar.getInstance();
            current_date.add(Calendar.MINUTE, -25);
            Calendar date_created = Calendar.getInstance();
            date_created.setTime(SQLUtil.toDate((String) token.get("created"), SQLUtil.FORMAT_TIMESTAMP));

            //Check if token is still valid within the time frame
            //Request new access token if not in the current period range
            if (current_date.after(date_created)) {
                String[] xargs = new String[]{(String) token.get("parent"), access};
                RequestAccess.main(xargs);
                token = (JSONObject) oParser.parse(new FileReader(access));
            }

            return (String) token.get("access_key");
        } catch (IOException ex) {
            return null;
        } catch (ParseException ex) {
            return null;
        }
    }

    private InventoryRecompute newRecompute(Collection<String> fasStockIDs) {
        InventoryRecompute loRecompute = new InventoryRecompute(poGRider, psBranchCode);
        loRecompute.setCondition("0");                       // counts are posted with condition "0"
        if (!poGRider.getIndustry().isEmpty()) {
            loRecompute.setIndustry(poGRider.getIndustry()); // same industry PostTransaction() uses
        }
        loRecompute.setStockIDs(fasStockIDs);
        return loRecompute;
    }

    private String describeDrift(List<InventoryRecompute.Result> faDrift) {
        StringBuilder loMsg = new StringBuilder();
        for (int lnIdx = 0; lnIdx < Math.min(5, faDrift.size()); lnIdx++) {
            InventoryRecompute.Result loRes = faDrift.get(lnIdx);
            loMsg.append("\n").append(loRes.psStockIDx).append(": stored ").append(loRes.pnStoredQty)
                    .append(", ledger ").append(loRes.pnCalcQty);
        }
        return loMsg.toString();
    }

    /**
     * Recomputes Inv_Master from Inv_Ledger for the whole branch (condition
     * "0") so that the quantity on hand copied into the count is accurate.
     * Silent when nothing differs.
     */
    public JSONObject recomputeInventory() throws SQLException, GuanzonException, ExecutionException {
        JSONObject loJSON = new JSONObject();

        InventoryRecompute loRecompute = newRecompute(null);          // null = every item of the branch
        if (!psIndustryCode.isEmpty()) {
            loRecompute.setIndustry(psIndustryCode);                   // same industry the candidate query uses
        }
        loRecompute.setBackupFolder(poGRider.getApplPath() + "/excel export");

        List<InventoryRecompute.Result> laDrift = loRecompute.getQuantityDrift();
        if (laDrift.isEmpty()) {
            loJSON.put("result", "success");
            return loJSON;
        }

        //one confirmation, unless the caller already decided with setCorrectDrift(true)
        if (!pbCorrectDrift) {
            final String lsMesg = laDrift.size() + " item(s) have an Inv_Master quantity that does not match the ledger."
                    + describeDrift(laDrift)
                    + "\n\nRecompute the inventory now? A backup file is created first.";

            boolean lbYes = onFxThread(() -> ShowMessageFX.YesNo(null, "Inventory Recompute", lsMesg));
            if (!lbYes) {
                loJSON.put("result", "error");
                loJSON.put("message", "Inventory recompute was cancelled. The count was not generated.");
                return loJSON;
            }
        }

        //audit approval for users below the audit level, same pattern as setInclusion()
        if (poGRider.getUserLevel() < UserRight.SUPERVISOR) {
            JSONObject loApproval = onFxThread(() -> ShowDialogFX.getUserApproval(poGRider));
            if ("error".equals((String) loApproval.get("result"))) {
                return loApproval;
            }
            if (Integer.parseInt(loApproval.get("nUserLevl").toString()) < UserRight.SUPERVISOR) {
                loJSON.put("result", "error");
                loJSON.put("message", "User is not an authorized approving officer.");
                return loJSON;
            }
        }

        try {
            if (!pbWthParent) {
                poGRider.beginTrans("UpdateRecord", "Inventory Recompute", SOURCE_CODE, getMaster().getTransactionNo());
            }
            int lnFixed = loRecompute.UpdateRecord();                 // writes the backup CSV first, then updates
            if (!pbWthParent) {
                poGRider.commitTrans();
            }
//        psRecomputeMsg = "\n" + lnFixed + " Inv_Master record(s) were recomputed. Backup: " + loRecompute.getBackupFile();
        } catch (IOException | SQLException | GuanzonException e) {
            if (!pbWthParent) {
                poGRider.rollbackTrans();
            }
            loJSON = new JSONObject();
            loJSON.put("result", "error");
            loJSON.put("message", "Unable to recompute Inv_Master: " + e.getMessage());
            return loJSON;
        }

        loJSON = new JSONObject();
        loJSON.put("result", "success");
        return loJSON;
    }

    private <T> T onFxThread(Callable<T> foCall) throws ExecutionException {
        if (Platform.isFxApplicationThread()) {
            try {
                return foCall.call();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        FutureTask<T> loTask = new FutureTask<>(foCall);
        Platform.runLater(loTask);
        try {
            return loTask.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }
}
