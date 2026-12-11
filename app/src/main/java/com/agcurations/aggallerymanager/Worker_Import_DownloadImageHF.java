package com.agcurations.aggallerymanager;

import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Data;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.File;
import java.io.OutputStream;
import java.net.CookieManager;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

public class Worker_Import_DownloadImageHF extends Worker {
    //Download image to holding folder
    public static final String TAG_WORKER_IMPORT_DOWNLOADIMAGEHF = "com.agcurations.aggallermanager.tag_worker_import_download_image_hf";

    public static final String IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE = "com.agcurations.aggallerymanager.intent.action.IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE";
    public static final String IMPORT_IMAGE_DOWNLOAD_ADDRESS = "com.agcurations.aggallerymanager.intent.action.IMPORT_IMAGE_DOWNLOAD_ADDRESS";
    public static final String IMPORT_IMAGE_DOWNLOAD_UAS = "com.agcurations.aggallerymanager.intent.action.IMPORT_IMAGE_DOWNLOAD_UAS";

    String gsImageDLAddress;
    String gsSourceWebpageAddress;
    String gsUserAgentString;

    public Worker_Import_DownloadImageHF(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
        gsImageDLAddress = getInputData().getString(IMPORT_IMAGE_DOWNLOAD_ADDRESS);
        gsSourceWebpageAddress = getInputData().getString(GlobalClass.EXTRA_STRING_WEB_ADDRESS);
        gsUserAgentString = getInputData().getString(IMPORT_IMAGE_DOWNLOAD_UAS);
    }

    @NonNull
    @Override
    public Result doWork() {
        GlobalClass globalClass = (GlobalClass) getApplicationContext();

        String sMessage;

        try{

            //Use the download manager to download the file:

            sMessage =  "Processing download.";
            globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);

            String sFileNameRaw = gsImageDLAddress;
            if(sFileNameRaw.contains("?")){
                sFileNameRaw = sFileNameRaw.substring(0,sFileNameRaw.lastIndexOf("?"));
            }
            if(sFileNameRaw.contains("/")){
                sFileNameRaw = sFileNameRaw.substring(sFileNameRaw.lastIndexOf("/") + 1);
            }
            String sFileName = GlobalClass.cleanFileNameViaTrim(sFileNameRaw);

            //Create a destination Uri for the file to be downloaded to, ensuring that the
            //  file name is unique:
            try {
                sFileName = URLDecoder.decode(sFileName, StandardCharsets.UTF_8.toString());
            } catch (Exception e){
                sMessage = "Worker_Import_DownloadImageHF:doWork(): Trouble with URL Decoder.";
                globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                return Result.failure(DataErrorMessage(sMessage));
            }
            String sOriginalFileName = sFileName;
            if(sFileName.length() > GlobalClass.AGGM_MAX_FILENAME_LENGTH){
                //Limit max length of file name or download manager will do it for you.
                String sFileBaseName = sFileName.substring(0, sFileName.lastIndexOf("."));
                String sFileExtension = sFileName.substring(sFileName.lastIndexOf("."));
                if(sFileExtension.length() > 5){
                    sMessage = "Worker_Import_DownloadImageHF:doWork(): File extension wierd. Not processing due to uncaptured case.";
                    globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                    return Result.failure(DataErrorMessage(sMessage));
                }
                int iAmountToTrim = sFileName.length() - GlobalClass.AGGM_MAX_FILENAME_LENGTH;
                sFileBaseName = sFileBaseName.substring(0, sFileBaseName.length() - iAmountToTrim);
                sFileBaseName = sFileBaseName.trim();
                sFileName = sFileBaseName + sFileExtension;


            }
            //Two locations must be checked to confirm that the filename is unique. The file's final
            //  destination is the Holding folder. The file's intermediate destination is
            //  the App-internal storage directory, as an app can only download files to their
            //  own storage location. This app will move the file from HoldingTemp to Holding
            //  to prevent Android DL cleanup from removing "unused files". Therefore, the
            //  file name must be unique to both locations.

            String sFileNameCandidate = sFileName; //FileName is non-jumbled at this point.
            String sMetadataFileName = "";

            boolean bFileNamesAreUnique = false;
            int iMaxIterations = 10000;
            int iIteration = 0;

            //Wait for the holding folder file list to become available:
            // This list merely holds file names created or about to be created to avoid
            // race condition if this worker is called simultaneously.
            if(!globalClass.IsHoldingFolderFileListAvailable()){
                sMessage = "Unable to create download filename. Download aborted.";
                globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                return Result.failure(DataErrorMessage(sMessage));
            }
            GlobalClass.gAB_OkReadWrite_DLHFNNList.set(false);

            while(!bFileNamesAreUnique) {
                iIteration++;
                sFileNameCandidate = GlobalClass.getUniqueFileName(GlobalClass.gUriImageDownloadHoldingFolder, sFileNameCandidate, true);
                //File must be downloaded to internal folder first due to Android restriction, and then moved:
                sFileNameCandidate = GlobalClass.getUniqueFileNameAppInternalTempStorage(GlobalClass.gfImageDownloadHoldingFolderTemp, sFileNameCandidate, false);

                //The metadata filename must also be available and have a base name of the media file:
                sMetadataFileName = sFileNameCandidate + ".tad";  //.dat extension but jumbled.
                sMetadataFileName = GlobalClass.getUniqueFileName(GlobalClass.gUriImageDownloadHoldingFolder, sMetadataFileName, false);
                sMetadataFileName = GlobalClass.getUniqueFileNameAppInternalTempStorage(GlobalClass.gfImageDownloadHoldingFolderTemp, sMetadataFileName, false);

                String sMetadataFileNameCompareString = sMetadataFileName.substring(0, sMetadataFileName.lastIndexOf("."));
                if(sMetadataFileNameCompareString.equals(sFileNameCandidate)){
                    //Check file names created this session to make sure this name is not perhaps created by another worker in parallel:
                    if(!GlobalClass.galsImageDownloadHoldingFolderNewNames.contains(sFileNameCandidate)) {
                        bFileNamesAreUnique = true;
                        GlobalClass.galsImageDownloadHoldingFolderNewNames.add(sFileNameCandidate); //Add this file name to a list of file names created in the holding folder to avoid race condition.
                        GlobalClass.gAB_OkReadWrite_DLHFNNList.set(true); //Tell other instances of this worker that the file name list is available again.
                        continue;
                    }
                } else {
                    sFileNameCandidate = sFileName + "_" + iIteration;
                }
                if(iIteration > iMaxIterations){
                    sMessage = "Too many files of the same name in holding folder or holding folder temporary storage.";
                    globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                    return Result.failure(DataErrorMessage(sMessage));
                }

            }
            sFileName = sFileNameCandidate;

            String sDownloadFolderRelativePath = GlobalClass.gsImageDownloadHoldingFolderTempRPath; //Android will DL to internal storage only.
            String sDownloadManagerDownloadFolder;
            File fExternalFilesDir = getApplicationContext().getExternalFilesDir(null);
            if(fExternalFilesDir != null) {
                sDownloadManagerDownloadFolder = fExternalFilesDir.getAbsolutePath() +
                        sDownloadFolderRelativePath;
            } else {
                sMessage = "Could not identify external files dir.";
                globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                return Result.failure(DataErrorMessage(sMessage));
            }

            // Copy session cookies from WebView
            android.webkit.CookieManager cookieManager = android.webkit.CookieManager.getInstance();
            String cookies = cookieManager.getCookie(gsImageDLAddress);

            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(gsImageDLAddress));
            request.setTitle("AGGallery+ Download Single Image")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE) //Make download notifications disappear when completed.
                    //Set to equivalent of binary file so that Android MediaStore will not try to index it,
                    //  and the user can't easily open it. https://stackoverflow.com/questions/6783921/which-mime-type-to-use-for-a-binary-file-thats-specific-to-my-program
                    .setMimeType("application/octet-stream")
                    .setDestinationInExternalFilesDir(getApplicationContext(), sDownloadFolderRelativePath, sFileName)
                    .addRequestHeader("Referer", gsSourceWebpageAddress)//Pass the webpage URL as the Referer to bypass anti-hotlinking rules
                    .addRequestHeader("User-Agent", gsUserAgentString);// Match the WebView's User-Agent
            if (cookies != null && !cookies.isEmpty()) {
                request.addRequestHeader("Cookie", cookies);
            }


            DownloadManager downloadManager = (DownloadManager) getApplicationContext().getSystemService(Context.DOWNLOAD_SERVICE);
            long lDownloadID = downloadManager.enqueue(request);
            long[] lDownloadIDs = new long[1];
            lDownloadIDs[0] = lDownloadID;

            //Call a worker to monitor the download and move the file into the holding folder out of the DM's reach:
            String sCallerID = "Worker_Import_DownloadImageHF:doWork()";
            Double dTimeStamp = GlobalClass.GetTimeStampDouble();
            Data dataDownloadPostProcessor = new Data.Builder()
                    .putString(GlobalClass.EXTRA_CALLER_ID, sCallerID)
                    .putDouble(GlobalClass.EXTRA_CALLER_TIMESTAMP, dTimeStamp)
                    .putString(Worker_DownloadPostProcessing.KEY_ARG_PATH_TO_MONITOR_FOR_DOWNLOADS, sDownloadManagerDownloadFolder)
                    .putString(Worker_DownloadPostProcessing.KEY_ARG_RELATIVE_PATH_TO_FOLDER, "Holding") //Holding folder name.
                    .putInt(Worker_DownloadPostProcessing.KEY_ARG_MEDIA_CATEGORY, GlobalClass.MEDIA_CATEGORY_IMAGES)
                    .putLongArray(Worker_DownloadPostProcessing.KEY_ARG_DOWNLOAD_IDS, lDownloadIDs)
                    .build();
            OneTimeWorkRequest otwrDownloadPostProcessor = new OneTimeWorkRequest.Builder(Worker_DownloadPostProcessing.class)
                    .setInputData(dataDownloadPostProcessor)
                    .addTag(Worker_DownloadPostProcessing.WORKER_TAG_DOWNLOAD_POST_PROCESSING) //To allow finding the worker later.
                    .build();
            WorkManager.getInstance(getApplicationContext()).enqueue(otwrDownloadPostProcessor);

            //Write a text file of the same file name to record details of the origin of the file. This
            //  text data file is to be used during the import process to add a bit of metadata.

            Uri uriImageMetadataFile;
            try {

                uriImageMetadataFile = DocumentsContract.createDocument(
                        GlobalClass.gcrContentResolver,
                        GlobalClass.gUriImageDownloadHoldingFolder,
                        GlobalClass.BASE_TYPE_TEXT, sMetadataFileName);

            } catch (Exception e) {
                sMessage = "Could not write metadata file for downloaded item.";
                globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                return Result.failure(DataErrorMessage(sMessage));
            }

            if(uriImageMetadataFile == null){
                sMessage = "Could not write metadata file for downloaded item.";
                globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                return Result.failure(DataErrorMessage(sMessage));
            }

            try {
                //Metadata file is read in routine Worker_Import_GetHoldingFolderDirectoryContents.java.
                OutputStream osImageMetadataFile = GlobalClass.gcrContentResolver.openOutputStream(uriImageMetadataFile, "wt");
                if(osImageMetadataFile == null){
                    sMessage = "Could not write metadata file for downloaded item.";
                    globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                    return Result.failure(DataErrorMessage(sMessage));
                }


                String sWebPageURL = gsSourceWebpageAddress;

                //...........
                //Clean Metadata before attempting to write it to a file:
                boolean bIllegalString;
                boolean bIllegalDataFound = false;

                //Line up a field name (for messaging to the user), and the field value.
                String[][] sFieldsAndData = {
                        {"WebPageURL"		    	,sWebPageURL			},
                        {"OriginalFileName"		    ,sOriginalFileName	    }};

                //Create a stringbuilder to provide a message to the user if illegal characters are found:
                StringBuilder sbDataIssueNarrative = new StringBuilder();

                //Search the fields for illegal characters, and if they are found, replace the illegal
                //  characters and prepare a message for the user:
                //Go through all of the "illegal" strings/characters:
                for(String[] sIllegalStringSet: GlobalClass.gsIllegalRecordStrings) {
                    //Go through all of the data fields:
                    for(int i = 0; i < sFieldsAndData.length; i++){
                        bIllegalString = sFieldsAndData[i][GlobalClass.CHECKABLE].contains(sIllegalStringSet[GlobalClass.CHECKABLE]);
                        if(bIllegalString) {
                            bIllegalDataFound = true;
                            sbDataIssueNarrative.append("Illegal string sequence ").append(sIllegalStringSet[GlobalClass.PRINTABLE]).append(" found in ").append(sFieldsAndData[i][GlobalClass.PRINTABLE]).append(" field.\n");
                            sbDataIssueNarrative.append("Original data: ").append(sFieldsAndData[i][GlobalClass.CHECKABLE]).append("\n");
                            sFieldsAndData[i][GlobalClass.CHECKABLE] = sFieldsAndData[i][GlobalClass.CHECKABLE].replace(sIllegalStringSet[GlobalClass.CHECKABLE],"");
                            sbDataIssueNarrative.append("Modified data: ").append(sFieldsAndData[i][GlobalClass.CHECKABLE]).append("\n\n");
                            switch (i){
                                case 0: sWebPageURL             = sFieldsAndData[i][1]; break;
                                case 1: sOriginalFileName       = sFieldsAndData[i][1]; break;
                            }
                        }
                    }
                }

                if(bIllegalDataFound){
                    //The illegal data should have been corrected by the validation routine. Notify the user:
                    sMessage = "Illegal data found while creating metadata file. May be a non-issue. Message: \n" + sbDataIssueNarrative;
                    globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                }
                //Data for file-write should now be devoid of any characters that would corrupt the file.
                //...........

                String sb = sWebPageURL + "\n" +
                        sOriginalFileName + "\n" +
                        GlobalClass.gicuCurrentUser.sUserName + "\n";
                osImageMetadataFile.write(sb.getBytes(StandardCharsets.UTF_8));

                osImageMetadataFile.flush();
                osImageMetadataFile.close();
            } catch (Exception e) {
                sMessage = "" + e.getMessage();
                Log.d("Worker_Import_DownloadImageHF", sMessage);
                globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
            }


            sMessage = "Operation complete.\n";
            sMessage = sMessage + "The download will continue in the background and will be available once completed.\n";

            globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);

        } catch (Exception e) {
            if(e.getMessage() != null) {
                sMessage = "Error: " + e.getMessage();
                globalClass.quickNotificationConfig(sMessage, IMPORT_IMAGE_DOWNLOAD_ACTION_RESPONSE);
                return Result.failure();
            }
        }
        
        return Result.success();
    }

    private Data DataErrorMessage(String sMessage){
        return new Data.Builder()
                .putString(GlobalClass.FAILURE_MESSAGE, sMessage)
                .build();
    }

    private void LogThis(String sRoutine, String sMainMessage, String sExtraErrorMessage){
        String sMessage = sMainMessage;
        if(sExtraErrorMessage != null){
            sMessage = sMessage + " " + sExtraErrorMessage;
        }
        Log.d("Worker_Import_DownloadImageHF:" + sRoutine, sMessage);
    }

}
